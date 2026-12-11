package com.zllcy.liverecord.service;

import com.zllcy.liverecord.domain.LiveStatus;
import com.zllcy.liverecord.domain.Platform;
import com.zllcy.liverecord.domain.RecordTask;
import com.zllcy.liverecord.platform.LivePlatformClient;
import com.zllcy.liverecord.platform.PlatformClientRegistry;
import com.zllcy.liverecord.platform.PlatformException;
import com.zllcy.liverecord.platform.RoomInfo;
import com.zllcy.liverecord.platform.RoomUrlParser;
import com.zllcy.liverecord.platform.StreamInfo;
import com.zllcy.liverecord.repository.RecordTaskRepository;
import com.zllcy.liverecord.service.RecordingManager.ActiveRecording;
import com.zllcy.liverecord.web.api.ApiException;
import com.zllcy.liverecord.web.api.dto.RecordingView;
import com.zllcy.liverecord.web.api.dto.TaskCreateRequest;
import com.zllcy.liverecord.web.api.dto.TaskUpdateRequest;
import com.zllcy.liverecord.web.api.dto.TaskView;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

@Service
public class TaskService {

    private static final Logger log = LoggerFactory.getLogger(TaskService.class);

    private final RecordTaskRepository taskRepository;
    private final RoomUrlParser roomUrlParser;
    private final PlatformClientRegistry clients;
    private final RecordingManager recordingManager;
    private final MonitorService monitorService;

    public TaskService(RecordTaskRepository taskRepository, RoomUrlParser roomUrlParser,
                       PlatformClientRegistry clients, RecordingManager recordingManager,
                       MonitorService monitorService) {
        this.taskRepository = taskRepository;
        this.roomUrlParser = roomUrlParser;
        this.clients = clients;
        this.recordingManager = recordingManager;
        this.monitorService = monitorService;
    }

    public List<TaskView> listTasks() {
        return taskRepository.findAllByOrderByCreatedAtDesc().stream()
                .map(this::toView)
                .toList();
    }

    public TaskView getTask(long id) {
        return toView(requireTask(id));
    }

    public TaskView createTask(TaskCreateRequest request) {
        Platform platform = Platform.from(request.platform());
        String roomId = roomUrlParser.parse(platform, request.room());
        if (taskRepository.findByPlatformAndRoomId(platform, roomId).isPresent()) {
            throw new ApiException(HttpStatus.CONFLICT, "该直播间已在监控列表中");
        }
        String quality = request.quality() == null || request.quality().isBlank()
                ? platform.getDefaultQuality()
                : request.quality().trim();
        if (!platform.supportsQuality(quality)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "不支持的清晰度: " + quality);
        }

        RecordTask task = new RecordTask();
        task.setPlatform(platform);
        task.setRoomId(roomId);
        task.setQuality(quality);
        task.setAutoRecord(request.autoRecord() == null || request.autoRecord());
        task.setEnabled(request.enabled() == null || request.enabled());
        task.setName(trimToNull(request.name()));
        task.setRemark(trimToNull(request.remark()));
        taskRepository.save(task);

        // 首次检测同步完成：开着自动录制且已开播时，等 ffmpeg 真正启动后再返回，
        // 前端可以在添加按钮上持续显示「启动中」，失败原因也会直接写进任务。
        monitorService.checkNow(task.getId());
        log.info("新增监控任务 [{}] {} 清晰度={}", platform, roomId, quality);
        return toView(task);
    }

    public TaskView updateTask(long id, TaskUpdateRequest request) {
        RecordTask task = requireTask(id);
        boolean shouldCheck = false;

        if (request.quality() != null) {
            String quality = request.quality().trim();
            if (!task.getPlatform().supportsQuality(quality)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "不支持的清晰度: " + quality);
            }
            task.setQuality(quality);
        }

        if (request.autoRecord() != null) {
            boolean turningOn = request.autoRecord() && !task.isAutoRecord();
            task.setAutoRecord(request.autoRecord());
            if (turningOn && task.isEnabled()) {
                shouldCheck = true;
            }
        }

        if (request.enabled() != null && request.enabled() != task.isEnabled()) {
            boolean enabling = request.enabled();
            task.setEnabled(enabling);
            if (enabling) {
                shouldCheck = true;
            } else {
                recordingManager.stop(id, StopReason.DISABLED);
            }
        }

        if (request.name() != null) {
            task.setName(trimToNull(request.name()));
        }
        if (request.remark() != null) {
            task.setRemark(trimToNull(request.remark()));
        }
        taskRepository.save(task);

        if (shouldCheck) {
            monitorService.requestCheck(id);
        }
        return toView(task);
    }

    public void deleteTask(long id) {
        RecordTask task = requireTask(id);
        recordingManager.stop(id, StopReason.DELETED);
        monitorService.forget(id);
        taskRepository.delete(task);
        log.info("删除监控任务 [{}] {}", task.getPlatform(), task.getRoomId());
    }

    /**
     * 立即检测一次并返回最新状态。
     */
    public TaskView checkTask(long id) {
        requireTask(id);
        monitorService.checkNow(id);
        return toView(requireTask(id));
    }

    /**
     * 手动开始录制（即使未开启自动录制）。
     */
    public TaskView startRecording(long id) {
        RecordTask task = requireTask(id);
        if (!task.isEnabled()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "任务已禁用，请先启用监控");
        }
        if (recordingManager.isRecording(id)) {
            throw new ApiException(HttpStatus.CONFLICT, "该任务正在录制中");
        }
        LivePlatformClient client = clients.get(task.getPlatform());

        RoomInfo info;
        try {
            info = client.fetchRoomInfo(task.getRoomId());
        } catch (PlatformException e) {
            task.setLiveStatus(LiveStatus.ERROR);
            task.setLastCheckedAt(Instant.now());
            task.setLastError("获取直播间信息失败: " + truncate(e.getMessage(), 900));
            taskRepository.save(task);
            throw new ApiException(HttpStatus.BAD_GATEWAY, "获取直播间信息失败: " + e.getMessage());
        }
        applySnapshot(task, info);
        task.setLastError(null);
        taskRepository.save(task);

        if (!info.isLive()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "直播间当前未开播，无法录制");
        }

        StreamInfo stream;
        try {
            stream = client.fetchStream(info.roomId(), task.getQuality());
        } catch (PlatformException e) {
            task.setLastError("获取直播流失败: " + truncate(e.getMessage(), 900));
            taskRepository.save(task);
            throw new ApiException(HttpStatus.BAD_GATEWAY, "获取直播流失败: " + e.getMessage());
        }

        try {
            recordingManager.start(task, info, stream, true);
        } catch (RecordingException e) {
            task.setLastError("录制启动失败: " + truncate(e.getMessage(), 900));
            taskRepository.save(task);
            throw new ApiException(e.getStatus(), e.getMessage());
        }
        log.info("手动开始录制 [{}] {}", task.getPlatform(), task.getRoomId());
        return toView(requireTask(id));
    }

    /**
     * 手动停止当前录制，同时关闭自动录制，避免下一次检测立即重新开录。
     */
    public TaskView stopRecording(long id) {
        RecordTask task = requireTask(id);
        if (!recordingManager.isRecording(id)) {
            throw new ApiException(HttpStatus.CONFLICT, "当前没有进行中的录制");
        }
        // 先持久化开关，确保停止后定时检测不会再自动拉起录制
        task.setAutoRecord(false);
        taskRepository.save(task);
        recordingManager.stop(id, StopReason.MANUAL);
        return toView(task);
    }

    private void applySnapshot(RecordTask task, RoomInfo info) {
        task.setLiveStatus(info.status());
        task.setLiveTitle(info.title());
        if (info.streamerName() != null && !info.streamerName().isBlank()) {
            task.setStreamerName(info.streamerName());
        }
        if (info.coverUrl() != null && !info.coverUrl().isBlank()) {
            task.setCoverUrl(info.coverUrl());
        }
        task.setLastCheckedAt(Instant.now());
    }

    private TaskView toView(RecordTask task) {
        ActiveRecording active = recordingManager.getActive(task.getId());
        RecordingView recordingView = null;
        if (active != null) {
            // 录制期间展示磁盘上实际写入的文件；MP4 输出时这里是原始封装的临时文件
            Path outputPath = active.getOutputPath();
            String relativePath = recordingManager.getRecordRoot().relativize(outputPath)
                    .toString().replace('\\', '/');
            recordingView = new RecordingView(
                    active.getStartedAt(),
                    Math.max(0, Duration.between(active.getStartedAt(), Instant.now()).getSeconds()),
                    active.currentSize(),
                    outputPath.getFileName().toString(),
                    relativePath);
        }
        String displayName = firstNonBlank(task.getName(), task.getStreamerName(), "房间 " + task.getRoomId());
        return new TaskView(
                task.getId(),
                task.getPlatform().name(),
                task.getPlatform().getLabel(),
                task.getRoomId(),
                task.getName(),
                task.getRemark(),
                displayName,
                task.getQuality(),
                task.getPlatform().qualityLabel(task.getQuality()),
                task.isAutoRecord(),
                task.isEnabled(),
                task.getLiveStatus().name(),
                task.getLiveStatus().getLabel(),
                task.getLiveTitle(),
                task.getStreamerName(),
                task.getCoverUrl(),
                task.getLastCheckedAt(),
                task.getLastError(),
                task.getCreatedAt(),
                recordingView);
    }

    private RecordTask requireTask(long id) {
        return taskRepository.findById(id)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "任务不存在"));
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return "";
    }

    private static String truncate(String value, int maxLength) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.length() <= maxLength ? trimmed : trimmed.substring(0, maxLength);
    }
}
