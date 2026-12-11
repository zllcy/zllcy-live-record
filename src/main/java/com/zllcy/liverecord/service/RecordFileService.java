package com.zllcy.liverecord.service;

import com.zllcy.liverecord.domain.Platform;
import com.zllcy.liverecord.domain.RecordStatus;
import com.zllcy.liverecord.service.RecordingManager.ActiveRecording;
import com.zllcy.liverecord.web.api.ApiException;
import com.zllcy.liverecord.web.api.dto.BatchDeleteResult;
import com.zllcy.liverecord.web.api.dto.BatchDeleteResult.BatchDeleteFailure;
import com.zllcy.liverecord.web.api.dto.FileView;
import com.zllcy.liverecord.web.api.dto.PreviewView;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.ResourceRegion;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 录制文件管理。直接递归扫描录制目录，文件夹层级就是平台 / 主播 / 日期等自定义结构；
 * 手动移动、重命名或删除文件后，刷新页面即可看到真实结果。
 */
@Service
public class RecordFileService {

    private static final Logger log = LoggerFactory.getLogger(RecordFileService.class);

    private static final int MAX_SCAN_DEPTH = 12;
    private static final int MAX_FILES = 2000;
    private static final Set<String> MEDIA_EXTENSIONS = Set.of(".mp4", ".flv", ".ts");
    private static final Pattern START_TIME = Pattern.compile("(\\d{8})-?(\\d{6})");
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("HHmmss");

    private final RecordingManager recordingManager;
    private final VideoPreviewService videoPreviewService;

    public RecordFileService(RecordingManager recordingManager, VideoPreviewService videoPreviewService) {
        this.recordingManager = recordingManager;
        this.videoPreviewService = videoPreviewService;
    }

    public List<FileView> listFiles() {
        Path root = recordingManager.getRecordRoot();
        if (!Files.isDirectory(root)) {
            return List.of();
        }
        List<FileView> files = new ArrayList<>();
        try (Stream<Path> stream = Files.walk(root, MAX_SCAN_DEPTH)) {
            stream.filter(this::isMediaFile).forEach(path -> {
                try {
                    files.add(toView(path));
                } catch (IOException e) {
                    log.debug("读取录制文件信息失败 {}: {}", path, e.getMessage());
                }
            });
        } catch (IOException | UncheckedIOException e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR,
                    "读取录制目录失败: " + e.getMessage());
        }
        files.sort(Comparator.comparing(FileView::startedAt,
                        Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(FileView::relativePath));
        if (files.size() > MAX_FILES) {
            return new ArrayList<>(files.subList(0, MAX_FILES));
        }
        return files;
    }

    public void deleteFile(String id) {
        Path path = requireFile(id);
        ensureActionable(path, "删除");
        try {
            Files.delete(path);
        } catch (IOException e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "删除文件失败: " + e.getMessage());
        }
        videoPreviewService.deletePreviews(path);
        log.info("删除录制文件 {}", relativePath(path));
    }

    /**
     * 批量删除。单个文件失败（录制中、转换中、不存在或磁盘删除失败）不会中断其余文件，
     * 返回成功删除的 ID 和失败原因，供页面汇总提示。
     */
    public BatchDeleteResult deleteFiles(List<String> ids) {
        List<String> uniqueIds = ids == null ? List.of() : ids.stream()
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        List<String> deletedIds = new ArrayList<>();
        List<BatchDeleteFailure> failures = new ArrayList<>();
        for (String id : uniqueIds) {
            try {
                deleteFile(id);
                deletedIds.add(id);
            } catch (ApiException e) {
                failures.add(new BatchDeleteFailure(id, e.getMessage()));
            } catch (Exception e) {
                log.warn("批量删除录制文件失败 id={}: {}", id, e.getMessage());
                failures.add(new BatchDeleteFailure(id, "删除失败"));
            }
        }
        log.info("批量删除录制文件完成：成功 {} 个，失败 {} 个", deletedIds.size(), failures.size());
        return new BatchDeleteResult(deletedIds, failures);
    }

    public ResponseEntity<Resource> download(String id) {
        Path path = requireFile(id);
        ensureActionable(path, "下载");
        Resource resource = new FileSystemResource(path);
        ContentDisposition disposition = ContentDisposition.attachment()
                .filename(path.getFileName().toString(), StandardCharsets.UTF_8)
                .build();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .contentType(mediaType(path))
                .body(resource);
    }

    /**
     * 准备浏览器可播放的预览。FLV / TS 首次调用会执行 ffmpeg 转封装，可能需要等待几秒。
     */
    public PreviewView preparePreview(String id) {
        Path path = requireFile(id);
        ensureActionable(path, "预览");
        videoPreviewService.prepare(path);
        return new PreviewView(path.getFileName().toString(), "/api/files/" + id + "/preview/content");
    }

    public ResponseEntity<ResourceRegion> previewContent(String id, String rangeHeader) {
        Path path = requireFile(id);
        ensureActionable(path, "预览");
        return videoPreviewService.content(path, rangeHeader);
    }

    private FileView toView(Path path) throws IOException {
        BasicFileAttributes attributes = Files.readAttributes(
                path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        Path relative = recordingManager.getRecordRoot().relativize(path);
        int segmentCount = relative.getNameCount();
        String folder = segmentCount > 1
                ? relative.subpath(0, segmentCount - 1).toString().replace('\\', '/')
                : "";
        String platformDir = segmentCount > 1 ? relative.getName(0).toString() : "";
        String streamer = segmentCount > 2 ? relative.getName(1).toString() : "";
        Platform platform = platformFrom(platformDir);

        ActiveRecording active = recordingManager.findActiveByPath(path);
        boolean recording = active != null;
        boolean processing = !recording && Files.exists(recordingManager.markerFor(path));
        RecordStatus status = recording
                ? RecordStatus.RECORDING
                : processing ? RecordStatus.PROCESSING : RecordStatus.COMPLETED;

        String fileName = path.getFileName().toString();
        Instant startedAt = parseStartedAt(fileName, attributes);
        Instant endedAt = recording ? null : attributes.lastModifiedTime().toInstant();
        Long durationSeconds = endedAt == null
                ? Math.max(0, Duration.between(startedAt, Instant.now()).getSeconds())
                : Math.max(0, Duration.between(startedAt, endedAt).getSeconds());
        long size = recording ? active.currentSize() : attributes.size();

        return new FileView(
                encodeId(relative.toString().replace('\\', '/')),
                platform == null ? (platformDir.isBlank() ? "OTHER" : platformDir.toUpperCase(Locale.ROOT))
                        : platform.name(),
                platform == null ? (platformDir.isBlank() ? "其他" : platformDir) : platform.getLabel(),
                streamer.isBlank() ? "未分类" : streamer,
                folder.isBlank() ? "" : folder,
                fileName,
                relative.toString().replace('\\', '/'),
                size,
                startedAt,
                endedAt,
                durationSeconds,
                status.name(),
                status.getLabel(),
                recording);
    }

    private Path requireFile(String id) {
        String relative;
        try {
            relative = new String(Base64.getUrlDecoder().decode(id), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "非法的文件标识");
        }
        if (relative.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "非法的文件标识");
        }
        Path path;
        try {
            path = recordingManager.resolveRelative(relative);
        } catch (IllegalArgumentException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "非法的文件路径");
        }
        if (!isMediaFile(path)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "文件不存在或已被删除");
        }
        return path;
    }

    private void ensureActionable(Path path, String action) {
        if (recordingManager.isActivePath(path)) {
            throw new ApiException(HttpStatus.CONFLICT, "录制进行中，无法" + action);
        }
        if (Files.exists(recordingManager.markerFor(path))) {
            throw new ApiException(HttpStatus.CONFLICT, "文件正在转换为 MP4，无法" + action);
        }
    }

    private boolean isMediaFile(Path path) {
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
            return false;
        }
        Path relative;
        try {
            relative = recordingManager.getRecordRoot().relativize(path);
        } catch (IllegalArgumentException e) {
            return false;
        }
        // 跳过隐藏文件与隐藏目录（如 .trash、系统缩略图目录）
        for (Path segment : relative) {
            if (segment.toString().startsWith(".")) {
                return false;
            }
        }
        String lower = path.getFileName().toString().toLowerCase(Locale.ROOT);
        return MEDIA_EXTENSIONS.stream().anyMatch(lower::endsWith);
    }

    private static String encodeId(String relativePath) {
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(relativePath.getBytes(StandardCharsets.UTF_8));
    }

    private static Platform platformFrom(String directory) {
        if (directory == null || directory.isBlank()) {
            return null;
        }
        return switch (directory.toLowerCase(Locale.ROOT)) {
            case "bilibili", "bili", "b站" -> Platform.BILIBILI;
            case "douyin", "dy", "抖音" -> Platform.DOUYIN;
            case "douyu", "斗鱼" -> Platform.DOUYU;
            case "huya", "虎牙" -> Platform.HUYA;
            default -> null;
        };
    }

    /**
     * 从文件名中的 yyyyMMdd-HHmmss 推断录制开始时间；自定义文件名没有该片段时使用文件创建时间。
     */
    private static Instant parseStartedAt(String fileName, BasicFileAttributes attributes) {
        Matcher matcher = START_TIME.matcher(fileName);
        if (matcher.find()) {
            try {
                LocalDate date = LocalDate.parse(matcher.group(1), DateTimeFormatter.BASIC_ISO_DATE);
                LocalTime time = LocalTime.parse(matcher.group(2), TIME_FORMAT);
                return LocalDateTime.of(date, time).atZone(ZoneId.systemDefault()).toInstant();
            } catch (DateTimeParseException ignored) {
                // 文件名中的数字不是合法日期，退回创建时间
            }
        }
        return attributes.creationTime().toInstant();
    }

    private static MediaType mediaType(Path path) {
        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
        if (name.endsWith(".mp4")) {
            return MediaType.parseMediaType("video/mp4");
        }
        if (name.endsWith(".ts")) {
            return MediaType.parseMediaType("video/mp2t");
        }
        return MediaType.parseMediaType("video/x-flv");
    }

    private String relativePath(Path path) {
        return recordingManager.getRecordRoot().relativize(path).toString().replace('\\', '/');
    }
}
