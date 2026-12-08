package com.zllcy.liverecord.service;

import com.zllcy.liverecord.config.AppProperties;
import com.zllcy.liverecord.domain.RecordFile;
import com.zllcy.liverecord.domain.RecordStatus;
import com.zllcy.liverecord.web.api.ApiException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.support.ResourceRegion;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpRange;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.TimeUnit;

/**
 * 为录制文件提供浏览器可播放的预览。FLV / TS 首次预览时用 ffmpeg 转封装为 MP4 并缓存，
 * MP4 文件则直接通过支持 Range 的接口播放。
 */
@Service
public class VideoPreviewService {

    private static final Logger log = LoggerFactory.getLogger(VideoPreviewService.class);
    private static final MediaType VIDEO_MP4 = MediaType.parseMediaType("video/mp4");
    private static final long PREVIEW_TIMEOUT_MINUTES = 30;

    private final RecordingManager recordingManager;
    private final FfmpegService ffmpegService;
    private final Path previewRoot;
    private final ConcurrentMap<Long, Object> previewLocks = new ConcurrentHashMap<>();

    public VideoPreviewService(AppProperties props, RecordingManager recordingManager,
                               FfmpegService ffmpegService) {
        this.recordingManager = recordingManager;
        this.ffmpegService = ffmpegService;
        Path dataFile = Path.of(props.getDataFile()).toAbsolutePath().normalize();
        Path dataParent = dataFile.getParent();
        this.previewRoot = (dataParent == null ? dataFile : dataParent).resolve("previews");
    }

    /**
     * 准备预览媒体。转换比较耗时，由页面在打开预览弹窗时调用，失败时可以给出明确原因。
     */
    public void prepare(RecordFile file) {
        mediaPath(file);
    }

    /**
     * 返回带 Range 支持的视频响应，浏览器可以边下边播并拖动进度条。
     */
    public ResponseEntity<ResourceRegion> content(RecordFile file, String rangeHeader) {
        Path media = mediaPath(file);
        long length;
        try {
            length = Files.size(media);
        } catch (IOException e) {
            throw new ApiException(HttpStatus.NOT_FOUND, "视频文件不存在或已被删除");
        }
        if (length <= 0) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "视频文件为空，无法预览");
        }

        FileSystemResource resource = new FileSystemResource(media);
        if (rangeHeader == null || rangeHeader.isBlank()) {
            return ResponseEntity.ok()
                    .contentType(VIDEO_MP4)
                    .contentLength(length)
                    .header(HttpHeaders.ACCEPT_RANGES, "bytes")
                    .body(new ResourceRegion(resource, 0, length));
        }

        List<HttpRange> ranges;
        try {
            ranges = HttpRange.parseRanges(rangeHeader);
        } catch (IllegalArgumentException e) {
            return rangeNotSatisfiable(length);
        }
        if (ranges.isEmpty()) {
            return rangeNotSatisfiable(length);
        }

        HttpRange range = ranges.get(0);
        long start = range.getRangeStart(length);
        long end = range.getRangeEnd(length);
        if (start >= length || start > end) {
            return rangeNotSatisfiable(length);
        }
        long count = end - start + 1;
        return ResponseEntity.status(HttpStatus.PARTIAL_CONTENT)
                .contentType(VIDEO_MP4)
                .header(HttpHeaders.ACCEPT_RANGES, "bytes")
                .body(new ResourceRegion(resource, start, count));
    }

    /**
     * 删除某个录制文件对应的预览缓存；失败仅记录日志，不影响文件本身的删除。
     */
    public void deletePreviews(long fileId) {
        if (!Files.isDirectory(previewRoot)) {
            return;
        }
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(previewRoot, previewGlob(fileId))) {
            for (Path preview : stream) {
                try {
                    Files.deleteIfExists(preview);
                } catch (IOException e) {
                    log.warn("删除预览缓存失败 {}: {}", preview, e.getMessage());
                }
            }
        } catch (IOException e) {
            log.warn("清理预览缓存失败 fileId={}: {}", fileId, e.getMessage());
        }
    }

    private Path mediaPath(RecordFile file) {
        Path source = resolveSource(file);
        if (source.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".mp4")) {
            return source;
        }
        return ensurePreview(file, source);
    }

    private Path resolveSource(RecordFile file) {
        if (file.getStatus() == RecordStatus.RECORDING || recordingManager.isRecordingFile(file.getId())) {
            throw new ApiException(HttpStatus.CONFLICT, "录制进行中，暂不能预览");
        }
        if (file.getStatus() == RecordStatus.PROCESSING) {
            throw new ApiException(HttpStatus.CONFLICT, "文件正在转换为 MP4，暂不能预览");
        }
        if (file.getRelativePath() == null || file.getRelativePath().isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "非法的文件路径");
        }
        Path source;
        try {
            source = recordingManager.resolveRelative(file.getRelativePath());
        } catch (IllegalArgumentException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "非法的文件路径");
        }
        if (!Files.isRegularFile(source)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "文件不存在或已被删除");
        }
        return source;
    }

    private Path ensurePreview(RecordFile file, Path source) {
        BasicFileAttributes attributes;
        try {
            attributes = Files.readAttributes(source, BasicFileAttributes.class);
        } catch (IOException e) {
            throw new ApiException(HttpStatus.NOT_FOUND, "文件不存在或已被删除");
        }
        String version = attributes.size() + "-" + attributes.lastModifiedTime().toMillis();
        Path target = previewRoot.resolve(file.getId() + "-" + version + ".mp4");
        Object lock = previewLocks.computeIfAbsent(file.getId(), key -> new Object());

        synchronized (lock) {
            if (isUsable(target)) {
                return target;
            }
            try {
                Files.createDirectories(previewRoot);
            } catch (IOException e) {
                throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR,
                        "无法创建预览缓存目录: " + e.getMessage());
            }
            generatePreview(source, target);
            deleteOldPreviews(file.getId(), target);
            return target;
        }
    }

    private void generatePreview(Path source, Path target) {
        FfmpegService.Snapshot ffmpeg = ffmpegService.check();
        if (!ffmpeg.available()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE,
                    "ffmpeg 不可用，无法生成预览: " + ffmpeg.error());
        }

        Path temp = target.resolveSibling(target.getFileName() + ".part");
        Process process = null;
        long startedAt = System.nanoTime();
        try {
            Files.deleteIfExists(temp);
            ProcessBuilder builder = new ProcessBuilder(
                    ffmpeg.executable(),
                    "-hide_banner", "-loglevel", "error", "-y",
                    "-i", source.toString(),
                    "-map", "0:v:0", "-map", "0:a:0?",
                    "-c", "copy",
                    "-movflags", "+faststart",
                    "-f", "mp4",
                    temp.toString());
            builder.redirectErrorStream(true);
            process = builder.start();

            ByteArrayOutputStream output = new ByteArrayOutputStream();
            Process running = process;
            Thread reader = Thread.ofVirtual().start(() -> {
                try (InputStream input = running.getInputStream()) {
                    input.transferTo(output);
                } catch (IOException ignored) {
                    // 进程结束时管道可能已经关闭
                }
            });

            boolean finished = process.waitFor(PREVIEW_TIMEOUT_MINUTES, TimeUnit.MINUTES);
            if (!finished) {
                process.destroyForcibly();
                throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "预览视频生成超时，请下载后观看");
            }
            reader.join(2000);
            if (process.exitValue() != 0) {
                throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR,
                        "无法转换视频格式: " + lastLine(output.toString(StandardCharsets.UTF_8)));
            }
            if (!Files.isRegularFile(temp) || Files.size(temp) <= 0) {
                throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "预览视频生成失败，请下载后观看");
            }
            moveReplacing(temp, target);
            long elapsedMs = (System.nanoTime() - startedAt) / 1_000_000;
            log.info("预览视频生成完成: {} -> {}（{} ms）", source.getFileName(), target.getFileName(), elapsedMs);
        } catch (IOException e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "预览视频生成失败: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            if (process != null) {
                process.destroyForcibly();
            }
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "预览视频生成被中断");
        } finally {
            try {
                Files.deleteIfExists(temp);
            } catch (IOException ignored) {
                // 临时文件清理失败不影响主流程
            }
        }
    }

    private boolean isUsable(Path path) {
        try {
            return Files.isRegularFile(path) && Files.size(path) > 0;
        } catch (IOException e) {
            return false;
        }
    }

    private void moveReplacing(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private void deleteOldPreviews(long fileId, Path keep) {
        if (!Files.isDirectory(previewRoot)) {
            return;
        }
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(previewRoot, previewGlob(fileId))) {
            for (Path preview : stream) {
                if (!preview.equals(keep)) {
                    Files.deleteIfExists(preview);
                }
            }
        } catch (IOException e) {
            log.warn("清理旧预览缓存失败 fileId={}: {}", fileId, e.getMessage());
        }
    }

    private String previewGlob(long fileId) {
        return fileId + "-*.mp4";
    }

    private String lastLine(String output) {
        if (output == null || output.isBlank()) {
            return "ffmpeg 未返回具体原因";
        }
        String line = output.lines()
                .map(String::trim)
                .filter(value -> !value.isEmpty())
                .reduce((first, second) -> second)
                .orElse("ffmpeg 未返回具体原因");
        return line.length() > 300 ? line.substring(0, 300) + "…" : line;
    }

    private ResponseEntity<ResourceRegion> rangeNotSatisfiable(long length) {
        return ResponseEntity.status(HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE)
                .header(HttpHeaders.CONTENT_RANGE, "bytes */" + length)
                .build();
    }
}
