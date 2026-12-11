package com.zllcy.liverecord.service;

import com.zllcy.liverecord.domain.LiveStatus;
import com.zllcy.liverecord.domain.Platform;
import com.zllcy.liverecord.domain.RecordTask;
import com.zllcy.liverecord.platform.PlatformClientRegistry;
import com.zllcy.liverecord.platform.RoomUrlParser;
import com.zllcy.liverecord.repository.RecordTaskRepository;
import com.zllcy.liverecord.web.api.dto.TaskView;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TaskServiceTest {

    @Mock
    private RecordTaskRepository taskRepository;
    @Mock
    private RoomUrlParser roomUrlParser;
    @Mock
    private PlatformClientRegistry clients;
    @Mock
    private RecordingManager recordingManager;
    @Mock
    private MonitorService monitorService;

    private TaskService taskService;

    @BeforeEach
    void setUp() {
        taskService = new TaskService(taskRepository, roomUrlParser, clients, recordingManager, monitorService);
    }

    @Test
    void stopRecordingTurnsOffAutoRecord() {
        RecordTask task = new RecordTask();
        task.setId(7L);
        task.setPlatform(Platform.BILIBILI);
        task.setRoomId("6");
        task.setQuality("10000");
        task.setAutoRecord(true);
        task.setLiveStatus(LiveStatus.LIVE);
        when(taskRepository.findById(7L)).thenReturn(Optional.of(task));
        when(recordingManager.isRecording(7L)).thenReturn(true);

        TaskView view = taskService.stopRecording(7L);

        assertFalse(task.isAutoRecord());
        assertFalse(view.autoRecord());
        // 先落盘关闭自动录制，再通知 ffmpeg 停止，避免检测线程重新拉起录制
        InOrder order = inOrder(taskRepository, recordingManager);
        order.verify(taskRepository).save(task);
        order.verify(recordingManager).stop(7L, StopReason.MANUAL);
    }
}
