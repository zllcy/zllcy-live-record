package com.zllcy.liverecord.service;

import com.zllcy.liverecord.config.AppProperties;
import com.zllcy.liverecord.domain.LiveStatus;
import com.zllcy.liverecord.domain.RecordTask;
import com.zllcy.liverecord.platform.LivePlatformClient;
import com.zllcy.liverecord.platform.PlatformClientRegistry;
import com.zllcy.liverecord.platform.RoomInfo;
import com.zllcy.liverecord.platform.StreamInfo;
import com.zllcy.liverecord.repository.RecordTaskRepository;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 定时检测直播间状态，开播后自动拉起录制。
 */
@Service
public class MonitorService {

    private static final Logger log = LoggerFactory.getLogger(MonitorService.class);

    private final RecordTaskRepository taskRepository;
    private final PlatformClientRegistry clients;
    private final RecordingManager recordingManager;
    private final AppProperties props;

    private final ExecutorService checkExecutor = Executors.newVirtualThreadPerTaskExecutor();
    private final Semaphore checkSlots;
    private final AtomicBoolean scanning = new AtomicBoolean(false);

    private final Map<Long, Object> taskLocks = new ConcurrentHashMap<>();
    private final Map<Long, Instant> lastCheckAttempts = new ConcurrentHashMap<>();
    private final Map<Long, Instant> lastStartAttempts = new ConcurrentHashMap<>();
    private final Map<Long, Integer> offlineCounts = new ConcurrentHashMap<>();

    public MonitorService(RecordTaskRepository taskRepository, PlatformClientRegistry clients,
                          RecordingManager recordingManager, AppProperties props) {
        this.taskRepository = taskRepository;
        this.clients = clients;
        this.recordingManager = recordingManager;
        this.props = props;
        this.checkSlots = new Semaphore(Math.max(1, props.getMonitor().getMaxParallelChecks()));
    }

    @Scheduled(fixedDelayString = "${app.monitor.scan-interval-ms:5000}",
            initialDelayString = "${app.monitor.initial-delay-ms:5000}")
    public void scan() {
        if (!scanning.compareAndSet(false, true)) {
            return;
        }
        try {
            Instant now = Instant.now();
            long interval = Math.max(5_000, props.getMonitor().getCheckIntervalMs());
            for (RecordTask task : taskRepository.findByEnabledTrue()) {
                Long id = task.getId();
                Instant last = lastCheckAttempts.get(id);
                if (last != null && last.plusMillis(interval).isAfter(now)) {
                    continue;
                }
                lastCheckAttempts.put(id, now);
                submitCheck(id, false);
            }
        } catch (Exception e) {
            log.error("扫描监控任务失败", e);
        } finally {
            scanning.set(false);
        }
    }

    /**
     * 同步检测一次。用于「立即检测」以及新增任务时的首次检查：
     * 任务启用且开着自动录制时，会在检测到开播后同步拉起录制，返回时 ffmpeg 已经启动。
     */
    public void checkNow(long taskId) {
        lastCheckAttempts.put(taskId, Instant.now());
        checkTask(taskId, true);
    }

    /**
     * 异步触发一次检测，用于启用任务或重新打开自动录制后立即拉取状态。
     */
    public void requestCheck(long taskId) {
        lastCheckAttempts.put(taskId, Instant.now());
        submitCheck(taskId, true);
    }

    public void forget(long taskId) {
        lastCheckAttempts.remove(taskId);
        lastStartAttempts.remove(taskId);
        offlineCounts.remove(taskId);
        taskLocks.remove(taskId);
    }

    private void submitCheck(long taskId, boolean force) {
        checkExecutor.execute(() -> {
            try {
                checkSlots.acquire();
                try {
                    checkTask(taskId, force);
                } finally {
                    checkSlots.release();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                log.error("检测任务 {} 时发生未捕获异常", taskId, e);
            }
        });
    }

    private void checkTask(long taskId, boolean force) {
        Object lock = taskLocks.computeIfAbsent(taskId, key -> new Object());
        synchronized (lock) {
            RecordTask task = taskRepository.findById(taskId).orElse(null);
            if (task == null) {
                return;
            }
            if (!task.isEnabled() && !force) {
                return;
            }

            LivePlatformClient client = clients.get(task.getPlatform());
            RoomInfo info;
            try {
                info = client.fetchRoomInfo(task.getRoomId());
            } catch (Exception e) {
                task.setLiveStatus(LiveStatus.ERROR);
                task.setLastCheckedAt(Instant.now());
                task.setLastError(truncate(e.getMessage(), 1000));
                saveQuietly(task);
                log.warn("检测直播间失败 [{}] {}: {}", task.getPlatform(), task.getRoomId(), e.getMessage());
                return;
            }

            LiveStatus previous = task.getLiveStatus();
            task.setLiveStatus(info.status());
            task.setLiveTitle(info.title());
            if (info.streamerName() != null && !info.streamerName().isBlank()) {
                task.setStreamerName(info.streamerName());
            }
            if (info.coverUrl() != null && !info.coverUrl().isBlank()) {
                task.setCoverUrl(info.coverUrl());
            }
            task.setLastCheckedAt(Instant.now());
            task.setLastError(null);

            if (info.isLive()) {
                offlineCounts.remove(taskId);
                if (previous != LiveStatus.LIVE) {
                    log.info("直播间开播 [{}] {} - {}",
                            task.getPlatform(), firstNonBlank(info.streamerName(), task.getRoomId()), info.title());
                }
                boolean autoStart = task.isEnabled()
                        && task.isAutoRecord()
                        && !recordingManager.isRecording(taskId);
                if (autoStart && cooldownElapsed(taskId)) {
                    lastStartAttempts.put(taskId, Instant.now());
                    try {
                        StreamInfo stream = client.fetchStream(info.roomId(), task.getQuality());
                        recordingManager.start(task, info, stream, false);
                    } catch (Exception e) {
                        task.setLastError("自动录制启动失败: " + truncate(e.getMessage(), 900));
                        log.warn("自动录制启动失败 [{}] {}: {}",
                                task.getPlatform(), task.getRoomId(), e.getMessage());
                    }
                }
            } else {
                if (previous == LiveStatus.LIVE) {
                    log.info("直播间已下播 [{}] {}", task.getPlatform(),
                            firstNonBlank(info.streamerName(), task.getRoomId()));
                }
                lastStartAttempts.remove(taskId);
                if (recordingManager.isRecording(taskId)) {
                    int offlineCount = offlineCounts.merge(taskId, 1, Integer::sum);
                    int confirmCount = Math.max(1, props.getMonitor().getOfflineConfirmCount());
                    if (offlineCount >= confirmCount) {
                        offlineCounts.remove(taskId);
                        recordingManager.stop(taskId, StopReason.OFFLINE);
                    }
                }
            }
            saveQuietly(task);
        }
    }

    private boolean cooldownElapsed(long taskId) {
        Instant lastAttempt = lastStartAttempts.get(taskId);
        return lastAttempt == null
                || lastAttempt.plusMillis(props.getMonitor().getAutoStartCooldownMs()).isBefore(Instant.now());
    }

    private void saveQuietly(RecordTask task) {
        try {
            taskRepository.save(task);
        } catch (Exception e) {
            log.warn("保存任务状态失败 id={}: {}", task.getId(), e.getMessage());
        }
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

    @PreDestroy
    public void shutdown() {
        checkExecutor.shutdownNow();
        try {
            checkExecutor.awaitTermination(3, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
