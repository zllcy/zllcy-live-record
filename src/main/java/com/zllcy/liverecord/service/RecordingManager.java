package com.zllcy.liverecord.service;

import com.zllcy.liverecord.config.AppProperties;
import com.zllcy.liverecord.domain.OutputFormat;
import com.zllcy.liverecord.domain.RecordFile;
import com.zllcy.liverecord.domain.RecordStatus;
import com.zllcy.liverecord.domain.RecordTask;
import com.zllcy.liverecord.platform.RoomInfo;
import com.zllcy.liverecord.platform.StreamInfo;
import com.zllcy.liverecord.repository.RecordFileRepository;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 管理 ffmpeg 进程：开播后拉起录制、下播/手动停止时优雅退出，并把结果写回数据库。
 */
@Service
public class RecordingManager implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(RecordingManager.class);

    private final AppProperties props;
    private final RecordFileRepository fileRepository;
    private final FfmpegService ffmpegService;
    private final SettingsService settingsService;
    private final Path recordRoot;
    private final Map<Long, ActiveRecording> active = new ConcurrentHashMap<>();
    /** 正在执行的 MP4 转换进程，应用关闭时需要一并终止。 */
    private final Map<Long, Process> conversions = new ConcurrentHashMap<>();
    private volatile boolean shuttingDown;

    public RecordingManager(AppProperties props, RecordFileRepository fileRepository,
                            FfmpegService ffmpegService, SettingsService settingsService) {
        this.props = props;
        this.fileRepository = fileRepository;
        this.ffmpegService = ffmpegService;
        this.settingsService = settingsService;
        this.recordRoot = Path.of(props.getRecordDir()).toAbsolutePath().normalize();
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            Files.createDirectories(recordRoot);
            log.info("录制文件目录: {}", recordRoot);
        } catch (IOException e) {
            log.error("无法创建录制目录 {}: {}", recordRoot, e.getMessage());
        }
        repairInterruptedRecords();
    }

    private void repairInterruptedRecords() {
        List<RecordFile> pending = new ArrayList<>(fileRepository.findByStatus(RecordStatus.RECORDING));
        pending.addAll(fileRepository.findByStatus(RecordStatus.PROCESSING));
        for (RecordFile file : pending) {
            try {
                Instant now = Instant.now();
                if (file.getEndedAt() == null) {
                    file.setEndedAt(now);
                }
                if (file.getStartedAt() != null) {
                    file.setDurationSeconds(Math.max(0,
                            Duration.between(file.getStartedAt(), file.getEndedAt()).getSeconds()));
                }

                String intermediate = file.getIntermediatePath();
                if (intermediate != null && !intermediate.isBlank()) {
                    Path source = resolveRelative(intermediate);
                    if (Files.isRegularFile(source)) {
                        file.setStatus(RecordStatus.PROCESSING);
                        file.setFileSize(sizeIfExists(intermediate));
                        file.setErrorMessage("应用重启，录制未正常结束");
                        fileRepository.save(file);
                        log.info("发现未完成录制的原始文件，准备转换为 MP4: {}", file.getRelativePath());
                        Thread.ofVirtual().name("mp4-repair-" + file.getId())
                                .start(() -> convertToMp4(file, RecordStatus.INTERRUPTED,
                                        "应用重启，录制未正常结束"));
                        continue;
                    }
                    Path target = resolveRelative(file.getRelativePath());
                    if (Files.isRegularFile(target)) {
                        // 转换可能已经完成，只是最终状态没有来得及保存
                        file.setIntermediatePath(null);
                        file.setStatus(RecordStatus.INTERRUPTED);
                        file.setFileSize(sizeIfExists(file.getRelativePath()));
                        file.setErrorMessage("应用重启，录制未正常结束");
                        fileRepository.save(file);
                        log.info("已将中断的录制标记为 INTERRUPTED: {}", file.getRelativePath());
                        continue;
                    }
                    file.setIntermediatePath(null);
                }

                file.setStatus(RecordStatus.INTERRUPTED);
                file.setFileSize(sizeIfExists(file.getRelativePath()));
                file.setErrorMessage("应用重启，录制未正常结束");
                fileRepository.save(file);
                log.info("已将中断的录制标记为 INTERRUPTED: {}", file.getRelativePath());
            } catch (Exception e) {
                log.warn("修复中断录制记录失败 id={}: {}", file.getId(), e.getMessage());
            }
        }
    }

    /**
     * 启动录制。方法内部会等待 2 秒，以便尽早发现 ffmpeg 启动失败。
     */
    public synchronized ActiveRecording start(RecordTask task, RoomInfo roomInfo, StreamInfo stream, boolean manual) {
        if (task.getId() == null) {
            throw new RecordingException("任务尚未保存，无法录制");
        }
        if (active.containsKey(task.getId())) {
            throw new RecordingException("该任务已有进行中的录制", HttpStatus.CONFLICT);
        }
        if (stream == null || stream.url() == null || stream.url().isBlank()) {
            throw new RecordingException("直播流地址为空");
        }
        FfmpegService.Snapshot ffmpeg = ffmpegService.check(false);
        if (!ffmpeg.available()) {
            throw new FfmpegUnavailableException(ffmpeg.error());
        }

        String streamer = firstNonBlank(
                roomInfo.streamerName(), task.getStreamerName(), task.getName(), "房间" + task.getRoomId());
        ZonedDateTime startedAt = ZonedDateTime.now();
        Path directory = recordRoot
                .resolve(task.getPlatform().name().toLowerCase(Locale.ROOT))
                .resolve(sanitizePath(streamer));
        try {
            Files.createDirectories(directory);
        } catch (IOException e) {
            throw new RecordingException("创建录制目录失败: " + e.getMessage());
        }

        OutputFormat outputFormat = settingsService.outputFormat();
        boolean convertToMp4 = outputFormat == OutputFormat.MP4;
        String extension = outputFormat == OutputFormat.AUTO || convertToMp4
                ? stream.fileExtension()
                : outputFormat.getExtension();
        String ffmpegFormat = convertToMp4
                ? stream.ffmpegFormat()
                : outputFormat == OutputFormat.AUTO
                        ? stream.ffmpegFormat()
                        : outputFormat.getFfmpegFormat();

        String baseName = RecordingFileNames.resolve(
                settingsService.fileNameTemplate(),
                streamer,
                task.getRoomId(),
                task.getPlatform(),
                startedAt);
        Path output;
        Path intermediate = null;
        if (convertToMp4) {
            Path[] paths = uniqueMp4Paths(directory, baseName, stream.fileExtension());
            output = paths[0];
            intermediate = paths[1];
        } else {
            output = uniquePath(directory, baseName, extension);
        }
        String relativePath = recordRoot.relativize(output).toString().replace('\\', '/');
        String intermediateRelative = intermediate == null
                ? null
                : recordRoot.relativize(intermediate).toString().replace('\\', '/');
        Path ffmpegOutput = intermediate == null ? output : intermediate;

        RecordFile file = new RecordFile();
        file.setTaskId(task.getId());
        file.setPlatform(task.getPlatform());
        file.setRoomId(roomInfo.roomId());
        file.setStreamerName(streamer);
        file.setRoomTitle(roomInfo.title());
        file.setFileName(output.getFileName().toString());
        file.setRelativePath(relativePath);
        file.setIntermediatePath(intermediateRelative);
        file.setFileSize(0);
        file.setStartedAt(startedAt.toInstant());
        file.setStatus(RecordStatus.RECORDING);
        fileRepository.save(file);

        Process process;
        try {
            process = new ProcessBuilder(buildCommand(ffmpeg.executable(), stream, ffmpegOutput, ffmpegFormat))
                    .redirectErrorStream(true)
                    .start();
        } catch (IOException e) {
            markFailed(file, "启动 ffmpeg 失败: " + e.getMessage());
            throw new RecordingException("启动 ffmpeg 失败: " + e.getMessage());
        }

        ActiveRecording recording = new ActiveRecording(
                task.getId(), file.getId(), file.getStartedAt(), ffmpegOutput, relativePath, process);
        active.put(task.getId(), recording);
        if (convertToMp4) {
            log.info("开始录制 [{}] {} - {} -> {}（原始封装 {}，结束后转换为 MP4: {}）", task.getPlatform(),
                    firstNonBlank(roomInfo.streamerName(), task.getRoomId()), roomInfo.title(),
                    toRelative(ffmpegOutput), ffmpegFormat, output.getFileName());
        } else {
            log.info("开始录制 [{}] {} - {} -> {}（格式 {}）", task.getPlatform(),
                    firstNonBlank(roomInfo.streamerName(), task.getRoomId()), roomInfo.title(),
                    toRelative(ffmpegOutput), outputFormat.getLabel());
        }

        Thread.ofVirtual().name("ffmpeg-log-" + task.getId()).start(() -> readLog(recording));
        Thread.ofVirtual().name("ffmpeg-watch-" + task.getId()).start(() -> watch(recording));

        try {
            if (!process.waitFor(2, TimeUnit.SECONDS)) {
                return recording;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return recording;
        }
        String tail = recording.logTail();
        throw new RecordingException("ffmpeg 启动后立即退出"
                + (tail.isBlank() ? "" : ": " + tail), HttpStatus.INTERNAL_SERVER_ERROR);
    }

    public void stop(long taskId, StopReason reason) {
        ActiveRecording recording = active.get(taskId);
        if (recording == null) {
            return;
        }
        if (recording.stopReason.compareAndSet(null, reason)) {
            try {
                OutputStream stdin = recording.process.getOutputStream();
                stdin.write("q\n".getBytes(StandardCharsets.US_ASCII));
                stdin.flush();
            } catch (IOException ignored) {
                // 进程可能已经退出
            }
            Thread.ofVirtual().name("ffmpeg-stop-" + taskId)
                    .start(() -> forceKillAfterGrace(recording));
            log.info("请求停止录制 task={} reason={}", taskId, reason);
        }
    }

    public boolean isRecording(long taskId) {
        return active.containsKey(taskId);
    }

    public boolean isRecordingFile(long fileId) {
        return findActiveByFileId(fileId) != null;
    }

    public ActiveRecording getActive(long taskId) {
        return active.get(taskId);
    }

    public ActiveRecording findActiveByFileId(long fileId) {
        for (ActiveRecording recording : active.values()) {
            if (recording.recordFileId == fileId) {
                return recording;
            }
        }
        return null;
    }

    public int activeCount() {
        return active.size();
    }

    public Path getRecordRoot() {
        return recordRoot;
    }

    public Path resolveRelative(String relativePath) {
        Path path = recordRoot.resolve(relativePath).normalize();
        if (!path.startsWith(recordRoot)) {
            throw new IllegalArgumentException("非法的文件路径");
        }
        return path;
    }

    private void readLog(ActiveRecording recording) {
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(recording.process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                recording.addLogLine(line);
                if (log.isDebugEnabled()) {
                    log.debug("[ffmpeg {}] {}", recording.taskId, line);
                }
            }
        } catch (IOException ignored) {
            // 进程结束时管道关闭属正常情况
        }
    }

    private void watch(ActiveRecording recording) {
        int exitCode;
        try {
            exitCode = recording.process.waitFor();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        finalizeRecording(recording, exitCode);
    }

    private void finalizeRecording(ActiveRecording recording, int exitCode) {
        if (!recording.finalized.compareAndSet(false, true)) {
            return;
        }
        active.remove(recording.taskId, recording);

        StopReason reason = recording.stopReason.get();
        RecordStatus status;
        if (reason == StopReason.OFFLINE) {
            status = RecordStatus.COMPLETED;
        } else if (reason != null) {
            status = RecordStatus.STOPPED;
        } else if (exitCode == 0) {
            status = RecordStatus.COMPLETED;
        } else {
            status = RecordStatus.FAILED;
        }

        String errorMessage = status == RecordStatus.FAILED
                ? truncate("ffmpeg 异常退出 (code " + exitCode + "): " + recording.logTail(), 1000)
                : null;

        try {
            RecordFile file = fileRepository.findById(recording.recordFileId).orElse(null);
            if (file == null) {
                return;
            }
            Instant endedAt = Instant.now();
            file.setEndedAt(endedAt);
            if (file.getStartedAt() != null) {
                file.setDurationSeconds(Math.max(0, Duration.between(file.getStartedAt(), endedAt).getSeconds()));
            }
            String intermediate = file.getIntermediatePath();
            boolean needsConversion = intermediate != null && !intermediate.isBlank();
            file.setFileSize(sizeIfExists(needsConversion ? intermediate : file.getRelativePath()));
            file.setStatus(status);
            file.setErrorMessage(errorMessage);
            fileRepository.save(file);
            log.info("录制结束 [{}] {} 状态={} 时长={}s 大小={}B", file.getPlatform(),
                    file.getFileName(), status, file.getDurationSeconds(), file.getFileSize());

            if (needsConversion) {
                file.setStatus(RecordStatus.PROCESSING);
                fileRepository.save(file);
                convertToMp4(file, status, errorMessage);
            }
        } catch (Exception e) {
            log.error("保存录制结果失败 recordFile={}: {}", recording.recordFileId, e.getMessage());
        }
    }

    /**
     * 把按直播流原始封装录制的文件转封装为 MP4。
     * 转换期间状态为 PROCESSING；失败则保留原始 FLV / TS 文件，避免录制内容丢失。
     */
    private void convertToMp4(RecordFile file, RecordStatus finalStatus, String originalError) {
        String intermediate = file.getIntermediatePath();
        if (intermediate == null || intermediate.isBlank()) {
            return;
        }
        if (shuttingDown) {
            log.info("应用关闭，暂不转换 MP4，将在下次启动时重试: {}", file.getRelativePath());
            return;
        }
        Path source;
        Path target;
        try {
            source = resolveRelative(intermediate);
            target = resolveRelative(file.getRelativePath());
        } catch (IllegalArgumentException e) {
            file.setIntermediatePath(null);
            file.setStatus(finalStatus);
            file.setErrorMessage(mergeMessages(originalError, "MP4 转换失败: " + e.getMessage()));
            fileRepository.save(file);
            return;
        }
        if (!Files.isRegularFile(source)) {
            file.setIntermediatePath(null);
            file.setStatus(finalStatus);
            file.setFileSize(sizeIfExists(file.getRelativePath()));
            file.setErrorMessage(mergeMessages(originalError, "原始录制文件不存在，无法转换 MP4"));
            fileRepository.save(file);
            return;
        }

        FfmpegService.Snapshot ffmpeg = ffmpegService.check(false);
        if (!ffmpeg.available()) {
            fallbackToIntermediate(file, source, finalStatus, originalError,
                    "ffmpeg 不可用，无法转换 MP4: " + ffmpeg.error());
            return;
        }

        try {
            Files.deleteIfExists(target);
        } catch (IOException e) {
            log.warn("删除未完成的 MP4 文件失败 {}: {}", target, e.getMessage());
        }

        log.info("开始转换 MP4: {} -> {}", toRelative(source), file.getRelativePath());
        ConversionResult result = remuxToMp4(file.getId(), ffmpeg.executable(), source, target);
        if (result.success()) {
            String relative = toRelative(target);
            file.setIntermediatePath(null);
            file.setFileName(target.getFileName().toString());
            file.setRelativePath(relative);
            file.setFileSize(sizeIfExists(relative));
            file.setStatus(finalStatus);
            file.setErrorMessage(originalError);
            fileRepository.save(file);
            try {
                Files.deleteIfExists(source);
            } catch (IOException e) {
                log.warn("删除已转换的原始文件失败 {}: {}", source, e.getMessage());
            }
            log.info("MP4 转换完成: {} -> {}（{}B）", toRelative(source), relative, file.getFileSize());
            return;
        }

        try {
            Files.deleteIfExists(target);
        } catch (IOException e) {
            log.warn("删除转换失败的 MP4 文件失败 {}: {}", target, e.getMessage());
        }
        if (shuttingDown) {
            // 应用关闭打断了转换：保持 PROCESSING 和原始文件，下次启动时重新转换
            log.info("应用关闭，MP4 转换中断，将在下次启动时重试: {}", file.getRelativePath());
            return;
        }
        fallbackToIntermediate(file, source, finalStatus, originalError,
                "MP4 转换失败，已保留原始录制文件"
                        + (result.message().isBlank() ? "" : ": " + result.message()));
    }

    private void fallbackToIntermediate(RecordFile file, Path source, RecordStatus finalStatus,
                                        String originalError, String conversionError) {
        String relative = toRelative(source);
        file.setIntermediatePath(null);
        file.setFileName(source.getFileName().toString());
        file.setRelativePath(relative);
        file.setFileSize(sizeIfExists(relative));
        file.setStatus(finalStatus);
        file.setErrorMessage(mergeMessages(originalError, conversionError));
        fileRepository.save(file);
        log.warn("MP4 转换失败，保留原始文件 {}: {}", relative, conversionError);
    }

    private ConversionResult remuxToMp4(Long fileId, String executable, Path source, Path target) {
        List<String> command = new ArrayList<>();
        command.add(executable);
        command.addAll(List.of(
                "-hide_banner", "-loglevel", "warning",
                "-fflags", "+genpts",
                "-i", source.toString(),
                "-map", "0:v?", "-map", "0:a?",
                "-c", "copy", "-sn", "-dn",
                "-avoid_negative_ts", "make_zero",
                "-movflags", "+faststart",
                "-f", "mp4", "-y", target.toString()));

        Process process = null;
        StringBuilder tail = new StringBuilder();
        try {
            process = new ProcessBuilder(command).redirectErrorStream(true).start();
            if (fileId != null) {
                conversions.put(fileId, process);
            }
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.isBlank()) {
                        continue;
                    }
                    if (!tail.isEmpty()) {
                        tail.append(" | ");
                    }
                    tail.append(line);
                    if (tail.length() > 1000) {
                        tail.delete(0, tail.length() - 1000);
                    }
                }
            }
            int exitCode = process.waitFor();
            boolean success = exitCode == 0 && Files.isRegularFile(target) && Files.size(target) > 0;
            if (success) {
                return new ConversionResult(true, "");
            }
            return new ConversionResult(false, truncate(
                    "ffmpeg exit " + exitCode + (tail.isEmpty() ? "" : ": " + tail), 1000));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            if (process != null) {
                process.destroyForcibly();
            }
            return new ConversionResult(false, "转换被中断");
        } catch (IOException e) {
            if (process != null) {
                process.destroyForcibly();
            }
            return new ConversionResult(false, e.getMessage());
        } finally {
            if (process != null && fileId != null) {
                conversions.remove(fileId, process);
            }
        }
    }

    private String toRelative(Path path) {
        return recordRoot.relativize(path).toString().replace('\\', '/');
    }

    private static String mergeMessages(String first, String second) {
        if (first == null || first.isBlank()) {
            return second;
        }
        if (second == null || second.isBlank()) {
            return first;
        }
        return truncate(first + "；" + second, 1000);
    }

    private void forceKillAfterGrace(ActiveRecording recording) {
        try {
            if (recording.process.waitFor(props.getRecording().getStopGraceMs(), TimeUnit.MILLISECONDS)) {
                return;
            }
            recording.process.destroy();
            if (!recording.process.waitFor(2000, TimeUnit.MILLISECONDS)) {
                recording.process.destroyForcibly();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            recording.process.destroyForcibly();
        }
    }

    private List<String> buildCommand(String executable, StreamInfo stream, Path output, String ffmpegFormat) {
        List<String> command = new ArrayList<>();
        command.add(executable);
        command.addAll(List.of("-hide_banner", "-loglevel", "warning", "-rw_timeout", "15000000"));

        Map<String, String> headers = new LinkedHashMap<>(stream.headers());
        String userAgent = headers.remove("User-Agent");
        if (userAgent == null || userAgent.isBlank()) {
            userAgent = AppProperties.DEFAULT_USER_AGENT;
        }
        command.add("-user_agent");
        command.add(sanitizeHeader(userAgent));

        StringBuilder headerBlock = new StringBuilder();
        headers.forEach((name, value) -> {
            if (name != null && value != null && !value.isBlank()) {
                headerBlock.append(name).append(": ").append(sanitizeHeader(value)).append("\r\n");
            }
        });
        if (!headerBlock.isEmpty()) {
            command.add("-headers");
            command.add(headerBlock.toString());
        }

        command.addAll(List.of("-reconnect", "1", "-reconnect_streamed", "1", "-reconnect_delay_max", "5"));
        command.add("-i");
        command.add(stream.url());
        command.addAll(List.of("-map", "0:v?", "-map", "0:a?", "-c", "copy", "-sn", "-dn"));
        command.add("-f");
        command.add(ffmpegFormat);
        command.add("-y");
        command.add(output.toString());
        return command;
    }

    private void markFailed(RecordFile file, String message) {
        try {
            file.setStatus(RecordStatus.FAILED);
            file.setEndedAt(Instant.now());
            file.setIntermediatePath(null);
            file.setErrorMessage(truncate(message, 1000));
            file.setFileSize(sizeIfExists(file.getRelativePath()));
            fileRepository.save(file);
        } catch (Exception e) {
            log.warn("写入失败录制记录时出错: {}", e.getMessage());
        }
    }

    private long sizeIfExists(String relativePath) {
        try {
            Path path = resolveRelative(relativePath);
            return Files.isRegularFile(path) ? Files.size(path) : 0L;
        } catch (Exception e) {
            return 0L;
        }
    }

    private static Path uniquePath(Path directory, String baseName, String extension) {
        Path candidate = directory.resolve(baseName + extension);
        int index = 2;
        while (Files.exists(candidate)) {
            candidate = directory.resolve(baseName + "_" + index + extension);
            index++;
        }
        return candidate;
    }

    /**
     * MP4 输出会同时占用最终文件和原始封装临时文件，二者都不能与已有文件冲突。
     *
     * @return [最终 MP4 路径, 原始封装临时文件路径]
     */
    private static Path[] uniqueMp4Paths(Path directory, String baseName, String sourceExtension) {
        int index = 1;
        while (true) {
            String suffix = index == 1 ? "" : "_" + index;
            Path target = directory.resolve(baseName + suffix + ".mp4");
            Path source = directory.resolve(baseName + suffix + sourceExtension);
            if (!Files.exists(target) && !Files.exists(source)) {
                return new Path[]{target, source};
            }
            index++;
        }
    }

    private record ConversionResult(boolean success, String message) {
    }

    private static String sanitizePath(String value) {
        String result = value == null ? "" : value;
        result = result.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_")
                .replaceAll("\\s+", " ")
                .trim();
        if (result.isBlank()) {
            result = "unknown";
        }
        if (result.length() > 60) {
            result = result.substring(0, 60).trim();
        }
        result = result.replaceAll("[. ]+$", "");
        return result.isBlank() ? "unknown" : result;
    }

    private static String sanitizeHeader(String value) {
        return value == null ? "" : value.replaceAll("[\\r\\n]", " ").trim();
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return "未知直播间";
    }

    private static String truncate(String value, int maxLength) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.length() <= maxLength ? trimmed : trimmed.substring(0, maxLength);
    }

    private void stopConversions() {
        if (conversions.isEmpty()) {
            return;
        }
        log.info("应用关闭，停止 {} 个 MP4 转换进程", conversions.size());
        for (Process process : conversions.values()) {
            process.destroy();
        }
        for (Process process : conversions.values()) {
            try {
                if (!process.waitFor(1500, TimeUnit.MILLISECONDS)) {
                    process.destroyForcibly();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                process.destroyForcibly();
                return;
            }
        }
    }

    @PreDestroy
    public void shutdown() {
        shuttingDown = true;
        stopConversions();
        if (active.isEmpty()) {
            return;
        }
        log.info("应用关闭，停止 {} 个录制进程", active.size());
        for (ActiveRecording recording : active.values()) {
            recording.stopReason.compareAndSet(null, StopReason.SHUTDOWN);
            try {
                OutputStream stdin = recording.process.getOutputStream();
                stdin.write("q\n".getBytes(StandardCharsets.US_ASCII));
                stdin.flush();
            } catch (IOException ignored) {
                // 进程可能已经退出
            }
        }
        for (ActiveRecording recording : active.values()) {
            try {
                if (!recording.process.waitFor(3, TimeUnit.SECONDS)) {
                    recording.process.destroy();
                    if (!recording.process.waitFor(1500, TimeUnit.MILLISECONDS)) {
                        recording.process.destroyForcibly();
                    }
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        try {
            Thread.sleep(300);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public static final class ActiveRecording {
        private final long taskId;
        private final long recordFileId;
        private final Instant startedAt;
        private final Path outputPath;
        private final String relativePath;
        private final Process process;
        private final AtomicReference<StopReason> stopReason = new AtomicReference<>();
        private final AtomicBoolean finalized = new AtomicBoolean();
        private final Deque<String> recentLog = new ArrayDeque<>();

        private ActiveRecording(long taskId, long recordFileId, Instant startedAt,
                                Path outputPath, String relativePath, Process process) {
            this.taskId = taskId;
            this.recordFileId = recordFileId;
            this.startedAt = startedAt;
            this.outputPath = outputPath;
            this.relativePath = relativePath;
            this.process = process;
        }

        public long getTaskId() {
            return taskId;
        }

        public long getRecordFileId() {
            return recordFileId;
        }

        public Instant getStartedAt() {
            return startedAt;
        }

        public Path getOutputPath() {
            return outputPath;
        }

        public String getRelativePath() {
            return relativePath;
        }

        public long currentSize() {
            try {
                return Files.isRegularFile(outputPath) ? Files.size(outputPath) : 0L;
            } catch (IOException e) {
                return 0L;
            }
        }

        synchronized void addLogLine(String line) {
            if (line == null || line.isBlank()) {
                return;
            }
            recentLog.addLast(line);
            while (recentLog.size() > 40) {
                recentLog.removeFirst();
            }
        }

        synchronized String logTail() {
            if (recentLog.isEmpty()) {
                return "";
            }
            List<String> lines = new ArrayList<>(recentLog);
            int from = Math.max(0, lines.size() - 6);
            return String.join(" | ", lines.subList(from, lines.size()));
        }
    }
}
