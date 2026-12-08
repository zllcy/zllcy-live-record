package com.zllcy.liverecord.service;

import com.zllcy.liverecord.domain.RecordFile;
import com.zllcy.liverecord.domain.RecordStatus;
import com.zllcy.liverecord.repository.RecordFileRepository;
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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

@Service
public class RecordFileService {

    private static final Logger log = LoggerFactory.getLogger(RecordFileService.class);

    private final RecordFileRepository fileRepository;
    private final RecordingManager recordingManager;
    private final VideoPreviewService videoPreviewService;

    public RecordFileService(RecordFileRepository fileRepository, RecordingManager recordingManager,
                             VideoPreviewService videoPreviewService) {
        this.fileRepository = fileRepository;
        this.recordingManager = recordingManager;
        this.videoPreviewService = videoPreviewService;
    }

    public List<FileView> listFiles(Long taskId) {
        List<RecordFile> files = taskId == null
                ? fileRepository.findTop500ByOrderByStartedAtDesc()
                : fileRepository.findTop500ByTaskIdOrderByStartedAtDesc(taskId);
        return files.stream().map(this::toView).toList();
    }

    public void deleteFile(long id) {
        RecordFile file = requireFile(id);
        if (file.getStatus() == RecordStatus.RECORDING || recordingManager.isRecordingFile(id)) {
            throw new ApiException(HttpStatus.CONFLICT, "录制进行中，无法删除文件");
        }
        if (file.getStatus() == RecordStatus.PROCESSING) {
            throw new ApiException(HttpStatus.CONFLICT, "文件正在转换为 MP4，无法删除");
        }
        try {
            Files.deleteIfExists(recordingManager.resolveRelative(file.getRelativePath()));
            String intermediate = file.getIntermediatePath();
            if (intermediate != null && !intermediate.isBlank()
                    && !intermediate.equals(file.getRelativePath())) {
                Files.deleteIfExists(recordingManager.resolveRelative(intermediate));
            }
        } catch (IOException e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "删除文件失败: " + e.getMessage());
        }
        fileRepository.delete(file);
        videoPreviewService.deletePreviews(id);
        log.info("删除录制文件 id={} {}", id, file.getRelativePath());
    }

    /**
     * 准备浏览器可播放的预览。FLV / TS 首次调用会执行 ffmpeg 转封装，可能需要等待几秒。
     */
    public PreviewView preparePreview(long id) {
        RecordFile file = requireFile(id);
        videoPreviewService.prepare(file);
        return new PreviewView(file.getFileName(), "/api/files/" + id + "/preview/content");
    }

    public ResponseEntity<ResourceRegion> previewContent(long id, String rangeHeader) {
        return videoPreviewService.content(requireFile(id), rangeHeader);
    }

    /**
     * 批量删除。单个文件失败（录制中、不存在或磁盘删除失败）不会中断其余文件，
     * 返回成功删除的 ID 和失败原因，供页面汇总提示。
     */
    public BatchDeleteResult deleteFiles(List<Long> ids) {
        List<Long> uniqueIds = ids == null ? List.of() : ids.stream()
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        List<Long> deletedIds = new ArrayList<>();
        List<BatchDeleteFailure> failures = new ArrayList<>();
        for (Long id : uniqueIds) {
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

    public ResponseEntity<Resource> download(long id) {
        RecordFile file = requireFile(id);
        if (file.getStatus() == RecordStatus.RECORDING || recordingManager.isRecordingFile(id)) {
            throw new ApiException(HttpStatus.CONFLICT, "录制进行中，暂不能下载");
        }
        if (file.getStatus() == RecordStatus.PROCESSING) {
            throw new ApiException(HttpStatus.CONFLICT, "文件正在转换为 MP4，暂不能下载");
        }
        Path path;
        try {
            path = recordingManager.resolveRelative(file.getRelativePath());
        } catch (IllegalArgumentException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "非法的文件路径");
        }
        if (!Files.isRegularFile(path)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "文件不存在或已被删除");
        }
        Resource resource = new FileSystemResource(path);
        ContentDisposition disposition = ContentDisposition.attachment()
                .filename(file.getFileName(), StandardCharsets.UTF_8)
                .build();
        MediaType mediaType;
        if (file.getRelativePath().endsWith(".mp4")) {
            mediaType = MediaType.parseMediaType("video/mp4");
        } else if (file.getRelativePath().endsWith(".ts")) {
            mediaType = MediaType.parseMediaType("video/mp2t");
        } else {
            mediaType = MediaType.parseMediaType("video/x-flv");
        }
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .contentType(mediaType)
                .body(resource);
    }

    private FileView toView(RecordFile file) {
        ActiveRecording active = recordingManager.findActiveByFileId(file.getId());
        boolean recording = active != null || file.getStatus() == RecordStatus.RECORDING;
        long size = active != null ? active.currentSize() : file.getFileSize();
        // MP4 输出在录制期间实际写入的是原始封装临时文件，展示时要与磁盘保持一致
        String fileName = file.getFileName();
        String relativePath = file.getRelativePath();
        if (active != null) {
            Path current = active.getOutputPath();
            fileName = current.getFileName().toString();
            relativePath = recordingManager.getRecordRoot().relativize(current)
                    .toString().replace('\\', '/');
        }
        return new FileView(
                file.getId(),
                file.getTaskId(),
                file.getPlatform().name(),
                file.getPlatform().getLabel(),
                file.getRoomId(),
                file.getStreamerName(),
                file.getRoomTitle(),
                fileName,
                relativePath,
                size,
                file.getStartedAt(),
                file.getEndedAt(),
                file.getDurationSeconds(),
                file.getStatus().name(),
                file.getStatus().getLabel(),
                file.getErrorMessage(),
                recording);
    }

    private RecordFile requireFile(long id) {
        return fileRepository.findById(id)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "录制文件不存在"));
    }
}
