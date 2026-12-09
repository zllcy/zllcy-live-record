package com.zllcy.liverecord.service;

import com.zllcy.liverecord.config.AppProperties;
import com.zllcy.liverecord.domain.OutputFormat;
import com.zllcy.liverecord.domain.RecordTask;
import com.zllcy.liverecord.platform.RoomInfo;
import com.zllcy.liverecord.platform.StreamInfo;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

/**
 * 管理 ffmpeg 进程：开播后拉起录制、下播/手动停止时优雅退出。
 * <p>
 * 录制文件不再写入 JSON：磁盘上的文件就是唯一数据源，进行中的录制保存在内存里。
 * MP4 输出会先按直播流原始封装写入 {@code .flv/.ts}，并通过同名的
 * {@code .mp4.pending} 空标记文件记录“录制结束后需要转封装”，应用异常退出后
 * 下次启动可以据此继续转换。
 */
@Service
@Order(1)
public class RecordingManager implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(RecordingManager.class);

    /** 启动恢复时遍历目录的最大深度，正常结构为 平台/主播/文件。 */
    private static final int MAX_SCAN_DEPTH = 8;

    private final AppProperties props;
    private final FfmpegService ffmpegService;
    private final SettingsService settingsService;
    private final Path recordRoot;
    private final Map<Long, ActiveRecording> active = new ConcurrentHashMap<>();
    /** 正在执行的 MP4 转换进程，key 为最终 MP4 路径，应用关闭时需要一并终止。 */
    private final Map<Path, Process> conversions = new ConcurrentHashMap<>();
    private volatile boolean shuttingDown;

    public RecordingManager(AppProperties props, FfmpegService ffmpegService,
                            SettingsService settingsService) {
        this.props = props;
        this.ffmpegService = ffmpegService;
        this.settingsService = settingsService;
        this.recordRoot = Path.of(props.getRecordDir()).toAbsolutePath().normalize();
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            Files.createDirectories(recordRoot);
            log.info("录制文件目录: {}（直接扫描目录，不保存文件索引）", recordRoot);
        } catch (IOException e) {
            log.error("无法创建录制目录 {}: {}", recordRoot, e.getMessage());
        }
        recoverPendingConversions();
    }

    /**
     * 启动时找出上次没有完成转封装的文件（.mp4.pending 标记），继续转换为 MP4。
     * 同时清理转换中断留下的 .mp4.part 临时文件。
     */
    private void recoverPendingConversions() {
        if (!Files.isDirectory(recordRoot)) {
            return;
        }
        List<Path> markers = new ArrayList<>();
        List<Path> temps = new ArrayList<>();
        try (Stream<Path> stream = Files.walk(recordRoot, MAX_SCAN_DEPTH)) {
            stream.filter(Files::isRegularFile).forEach(path -> {
                String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
                if (name.endsWith(Mp4ConversionFiles.MARKER_SUFFIX)) {
                    markers.add(path);
                } else if (name.endsWith(Mp4ConversionFiles.TEMP_SUFFIX)) {
                    temps.add(path);
                }
            });
        } catch (IOException | UncheckedIOException e) {
            log.warn("扫描待转换文件失败: {}", e.getMessage());
            return;
        }

        Set<Path> runningTemps = new HashSet<>();
        for (Path marker : markers) {
            try {
                Path target = Mp4ConversionFiles.targetForMarker(marker);
                String base = Mp4ConversionFiles.baseName(target);
                Path source = findSource(target.getParent(), base);
                if (source == null) {
                    deleteQuietly(marker);
                    if (Files.isRegularFile(target)) {
                        log.info("MP4 已存在，清理转换标记: {}", toRelative(marker));
                    } else {
                        log.info("原始录制文件已不存在，清理转换标记: {}", toRelative(marker));
                    }
                    continue;
                }
                Path temp = Mp4ConversionFiles.tempFor(target);
                runningTemps.add(temp);
                deleteQuietly(temp);
                log.info("发现未完成的 MP4 转换，准备继续: {} -> {}",
                        toRelative(source), toRelative(target));
                Thread.ofVirtual().name("mp4-recover-" + target.getFileName())
                        .start(() -> convertToMp4(source, target, marker, "应用重启，继续完成 MP4 转换"));
            } catch (Exception e) {
                log.warn("恢复 MP4 转换失败 {}: {}", toRelative(marker), e.getMessage());
            }
        }
        // 没有任何标记的 .mp4.part 都是上次中断的残留，直接删除
        for (Path temp : temps) {
            if (!runningTemps.contains(temp)) {
                deleteQuietly(temp);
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
        Path ffmpegOutput;
        Path mp4Target = null;
        Path marker = null;
        if (convertToMp4) {
            Path[] paths = uniqueMp4Paths(directory, baseName, stream.fileExtension());
            mp4Target = paths[0];
            ffmpegOutput = paths[1];
            marker = markerFor(mp4Target);
            try {
                Files.createFile(marker);
            } catch (IOException e) {
                throw new RecordingException("创建 MP4 转换标记失败: " + e.getMessage());
            }
        } else {
            ffmpegOutput = uniquePath(directory, baseName, extension);
        }

        Process process;
        try {
            process = new ProcessBuilder(buildCommand(ffmpeg.executable(), stream, ffmpegOutput, ffmpegFormat))
                    .redirectErrorStream(true)
                    .start();
        } catch (IOException e) {
            cleanupStartFailure(ffmpegOutput, marker);
            throw new RecordingException("启动 ffmpeg 失败: " + e.getMessage());
        }

        ActiveRecording recording = new ActiveRecording(
                task.getId(), startedAt.toInstant(), ffmpegOutput, mp4Target, marker, process);
        active.put(task.getId(), recording);
        if (convertToMp4) {
            log.info("开始录制 [{}] {} - {} -> {}（原始封装 {}，结束后转换为 MP4: {}）", task.getPlatform(),
                    firstNonBlank(roomInfo.streamerName(), task.getRoomId()), roomInfo.title(),
                    toRelative(ffmpegOutput), ffmpegFormat, mp4Target.getFileName());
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

    public ActiveRecording getActive(long taskId) {
        return active.get(taskId);
    }

    /** 文件是否正在被某个任务写入。 */
    public boolean isActivePath(Path path) {
        return findActiveByPath(path) != null;
    }

    public ActiveRecording findActiveByPath(Path path) {
        Path normalized = path.toAbsolutePath().normalize();
        for (ActiveRecording recording : active.values()) {
            if (recording.outputPath.equals(normalized)) {
                return recording;
            }
        }
        return null;
    }

    /** 文件是否处于 MP4 转封装阶段（存在待转换标记且不在录制中）。 */
    public boolean isProcessingPath(Path path) {
        return !isActivePath(path) && Files.exists(markerFor(path));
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

    /**
     * 某个媒体文件对应的 MP4 转换标记。录制原文件为 foo.flv 时标记为 foo.mp4.pending，
     * 最终 MP4 为 foo.mp4 时使用同一个标记。
     */
    public Path markerFor(Path mediaPath) {
        return Mp4ConversionFiles.markerFor(mediaPath);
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
        long size = sizeIfExists(recording.outputPath);
        String outcome;
        if (reason == StopReason.OFFLINE) {
            outcome = "直播结束";
        } else if (reason == StopReason.SHUTDOWN) {
            outcome = "应用关闭";
        } else if (reason != null) {
            outcome = "手动停止";
        } else if (exitCode == 0) {
            outcome = "ffmpeg 正常退出";
        } else {
            outcome = "ffmpeg 异常退出 (code " + exitCode + ")";
        }
        log.info("录制结束 [{}] {} 原因={} 大小={}B",
                toRelative(recording.outputPath), recording.outputPath.getFileName(), outcome, size);

        if (recording.targetPath != null) {
            convertToMp4(recording.outputPath, recording.targetPath, recording.markerPath, outcome);
        }
    }

    /**
     * 把按直播流原始封装录制的文件转封装为 MP4。
     * 成功后删除原始文件与标记；失败或应用关闭时保留原始文件，标记决定是否在下次启动重试。
     */
    private void convertToMp4(Path source, Path target, Path marker, String note) {
        if (shuttingDown) {
            log.info("应用关闭，暂不转换 MP4，将在下次启动时重试: {}", toRelative(source));
            return;
        }
        if (!Files.isRegularFile(source)) {
            deleteQuietly(marker);
            log.warn("原始录制文件不存在，跳过 MP4 转换: {}", toRelative(source));
            return;
        }

        Path temp = Mp4ConversionFiles.tempFor(target);
        FfmpegService.Snapshot ffmpeg = ffmpegService.check(false);
        if (!ffmpeg.available()) {
            deleteQuietly(temp);
            deleteQuietly(marker);
            log.warn("ffmpeg 不可用，保留原始录制文件 {}: {}", toRelative(source), ffmpeg.error());
            return;
        }

        deleteQuietly(temp);
        log.info("开始转换 MP4: {} -> {}（{}）", toRelative(source), toRelative(target), note);
        ConversionResult result = remuxToMp4(target, ffmpeg.executable(), source, temp);
        if (result.success()) {
            try {
                moveIntoPlace(temp, target);
            } catch (IOException e) {
                deleteQuietly(temp);
                if (shuttingDown) {
                    log.info("应用关闭，MP4 转换中断，将在下次启动时重试: {}", toRelative(source));
                    return;
                }
                deleteQuietly(marker);
                log.warn("MP4 转换失败，保留原始文件 {}: {}", toRelative(source), e.getMessage());
                return;
            }
            deleteQuietly(source);
            deleteQuietly(marker);
            log.info("MP4 转换完成: {} -> {}（{}B）",
                    toRelative(source), toRelative(target), sizeIfExists(target));
            return;
        }

        deleteQuietly(temp);
        if (shuttingDown) {
            log.info("应用关闭，MP4 转换中断，将在下次启动时重试: {}", toRelative(source));
            return;
        }
        deleteQuietly(marker);
        log.warn("MP4 转换失败，保留原始录制文件 {}: {}", toRelative(source), result.message());
    }

    private ConversionResult remuxToMp4(Path key, String executable, Path source, Path temp) {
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
                "-f", "mp4", "-y", temp.toString()));

        Process process = null;
        StringBuilder tail = new StringBuilder();
        try {
            process = new ProcessBuilder(command).redirectErrorStream(true).start();
            conversions.put(key, process);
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
            boolean success = exitCode == 0 && Files.isRegularFile(temp) && Files.size(temp) > 0;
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
            if (process != null) {
                conversions.remove(key, process);
            }
        }
    }

    private void moveIntoPlace(Path temp, Path target) throws IOException {
        try {
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private void cleanupStartFailure(Path output, Path marker) {
        deleteQuietly(marker);
        try {
            if (Files.isRegularFile(output) && Files.size(output) == 0) {
                Files.deleteIfExists(output);
            }
        } catch (IOException ignored) {
            // 清理失败不影响错误返回
        }
    }

    private Path findSource(Path directory, String base) {
        for (String extension : List.of(".flv", ".ts")) {
            Path candidate = directory.resolve(base + extension);
            if (Files.isRegularFile(candidate)) {
                return candidate;
            }
        }
        return null;
    }

    private String toRelative(Path path) {
        if (path.startsWith(recordRoot)) {
            return recordRoot.relativize(path).toString().replace('\\', '/');
        }
        return path.toString().replace('\\', '/');
    }

    private void deleteQuietly(Path path) {
        if (path == null) {
            return;
        }
        try {
            Files.deleteIfExists(path);
        } catch (IOException e) {
            log.warn("删除文件失败 {}: {}", toRelative(path), e.getMessage());
        }
    }

    private long sizeIfExists(Path path) {
        try {
            return Files.isRegularFile(path) ? Files.size(path) : 0L;
        } catch (IOException e) {
            return 0L;
        }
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
     * MP4 输出会同时占用最终文件、原始封装临时文件和转换标记，三者都不能与已有文件冲突。
     *
     * @return [最终 MP4 路径, 原始封装临时文件路径]
     */
    private static Path[] uniqueMp4Paths(Path directory, String baseName, String sourceExtension) {
        int index = 1;
        while (true) {
            String suffix = index == 1 ? "" : "_" + index;
            Path target = directory.resolve(baseName + suffix + ".mp4");
            Path source = directory.resolve(baseName + suffix + sourceExtension);
            Path marker = Mp4ConversionFiles.markerFor(target);
            if (!Files.exists(target) && !Files.exists(source) && !Files.exists(marker)) {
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
        private final Instant startedAt;
        private final Path outputPath;
        /** MP4 输出的最终文件；原生 FLV / TS 录制为 null。 */
        private final Path targetPath;
        private final Path markerPath;
        private final Process process;
        private final AtomicReference<StopReason> stopReason = new AtomicReference<>();
        private final AtomicBoolean finalized = new AtomicBoolean();
        private final Deque<String> recentLog = new ArrayDeque<>();

        private ActiveRecording(long taskId, Instant startedAt, Path outputPath,
                                Path targetPath, Path markerPath, Process process) {
            this.taskId = taskId;
            this.startedAt = startedAt;
            this.outputPath = outputPath;
            this.targetPath = targetPath;
            this.markerPath = markerPath;
            this.process = process;
        }

        public long getTaskId() {
            return taskId;
        }

        public Instant getStartedAt() {
            return startedAt;
        }

        /** 磁盘上实际正在写入的文件（MP4 输出时是原始封装的 FLV / TS）。 */
        public Path getOutputPath() {
            return outputPath;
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
