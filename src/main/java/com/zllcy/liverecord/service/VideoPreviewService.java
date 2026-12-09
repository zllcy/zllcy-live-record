package com.zllcy.liverecord.service;

import com.zllcy.liverecord.config.AppProperties;
import com.zllcy.liverecord.web.api.ApiException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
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
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * 为录制文件提供浏览器可播放的预览。FLV / TS 首次预览时用 ffmpeg 转封装为 MP4 并缓存，
 * MP4 文件则直接通过支持 Range 的接口播放。
 * <p>
 * 缓存文件名使用相对路径的哈希，因此不依赖任何文件索引；文件被移动或删除后，
 * 旧缓存最多成为孤儿文件，不会影响新的扫描结果。
 */
@Service
@Order(2)
public class VideoPreviewService implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(VideoPreviewService.class);
    private static final MediaType VIDEO_MP4 = MediaType.parseMediaType("video/mp4");
    private static final long PREVIEW_TIMEOUT_MINUTES = 30;

    private final FfmpegService ffmpegService;
    private final Path recordRoot;
    private final Path previewRoot;
    private final ConcurrentMap<String, Object> previewLocks = new ConcurrentHashMap<>();

    public VideoPreviewService(AppProperties props, FfmpegService ffmpegService) {
        this.ffmpegService = ffmpegService;
        this.previewRoot = props.dataDirPath().resolve("previews");
        this.recordRoot = Path.of(props.getRecordDir()).toAbsolutePath().normalize();
    }

    @Override
    public void run(ApplicationArguments args) {
        cleanupPreviewCache();
    }

    /**
     * 清理录制目录中已不存在文件的预览缓存。手动移动或删除文件后重启服务即可释放空间。
     */
    private void cleanupPreviewCache() {
        if (!Files.isDirectory(previewRoot)) {
            return;
        }
        Set<String> prefixes = new HashSet<>();
        if (Files.isDirectory(recordRoot)) {
            try (Stream<Path> stream = Files.walk(recordRoot, 12)) {
                stream.filter(Files::isRegularFile).forEach(path -> {
                    String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
                    if (name.endsWith(".mp4") || name.endsWith(".flv") || name.endsWith(".ts")) {
                        prefixes.add(cacheKey(path) + "-");
                    }
                });
            } catch (IOException | UncheckedIOException e) {
                log.warn("扫描录制目录以清理预览缓存失败: {}", e.getMessage());
                return;
            }
        }
        int removed = 0;
        try (Stream<Path> stream = Files.list(previewRoot)) {
            for (Path preview : stream.toList()) {
                if (!Files.isRegularFile(preview)) {
                    continue;
                }
                String name = preview.getFileName().toString();
                boolean keep = prefixes.stream().anyMatch(name::startsWith);
                if (!keep && Files.deleteIfExists(preview)) {
                    removed++;
                }
            }
        } catch (IOException | UncheckedIOException e) {
            log.warn("清理预览缓存失败: {}", e.getMessage());
        }
        if (removed > 0) {
            log.info("已清理 {} 个失效的预览缓存", removed);
        }
    }

    /**
     * 准备预览媒体。转换比较耗时，由页面在打开预览弹窗时调用，失败时可以给出明确原因。
     */
    public void prepare(Path source) {
        mediaPath(source);
    }

    /**
     * 返回带 Range 支持的视频响应，浏览器可以边下边播并拖动进度条。
     */
    public ResponseEntity<ResourceRegion> content(Path source, String rangeHeader) {
        Path media = mediaPath(source);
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
    public void deletePreviews(Path source) {
        String key = cacheKey(source);
        if (!Files.isDirectory(previewRoot)) {
            return;
        }
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(previewRoot, previewGlob(key))) {
            for (Path preview : stream) {
                try {
                    Files.deleteIfExists(preview);
                } catch (IOException e) {
                    log.warn("删除预览缓存失败 {}: {}", preview, e.getMessage());
                }
            }
        } catch (IOException e) {
            log.warn("清理预览缓存失败 key={}: {}", key, e.getMessage());
        }
    }

    private Path mediaPath(Path file) {
        Path source = resolveSource(file);
        if (source.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".mp4")) {
            return source;
        }
        return ensurePreview(source);
    }

    private Path resolveSource(Path file) {
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "文件不存在或已被删除");
        }
        return file;
    }

    private Path ensurePreview(Path source) {
        BasicFileAttributes attributes;
        try {
            attributes = Files.readAttributes(source, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        } catch (IOException e) {
            throw new ApiException(HttpStatus.NOT_FOUND, "文件不存在或已被删除");
        }
        String key = cacheKey(source);
        String version = attributes.size() + "-" + attributes.lastModifiedTime().toMillis();
        Path target = previewRoot.resolve(key + "-" + version + ".mp4");
        Object lock = previewLocks.computeIfAbsent(key, ignored -> new Object());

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
            deleteOldPreviews(key, target);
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

    private void deleteOldPreviews(String key, Path keep) {
        if (!Files.isDirectory(previewRoot)) {
            return;
        }
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(previewRoot, previewGlob(key))) {
            for (Path preview : stream) {
                if (!preview.equals(keep)) {
                    Files.deleteIfExists(preview);
                }
            }
        } catch (IOException e) {
            log.warn("清理旧预览缓存失败 key={}: {}", key, e.getMessage());
        }
    }

    private String previewGlob(String key) {
        return key + "-*.mp4";
    }

    /** 缓存标识只取决于文件在录制目录中的相对位置，重命名或移动后自然切换。 */
    private static String cacheKey(Path source) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(source.toAbsolutePath().normalize().toString()
                    .getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash, 0, 16);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("无法计算预览缓存标识", e);
        }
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
