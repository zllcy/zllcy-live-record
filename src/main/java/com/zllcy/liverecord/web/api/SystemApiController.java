package com.zllcy.liverecord.web.api;

import com.zllcy.liverecord.repository.RecordTaskRepository;
import com.zllcy.liverecord.service.FfmpegService;
import com.zllcy.liverecord.service.RecordingManager;
import com.zllcy.liverecord.web.api.dto.SystemView;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.file.FileStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;

@RestController
@RequestMapping("/api/system")
public class SystemApiController {

    private final FfmpegService ffmpegService;
    private final RecordingManager recordingManager;
    private final RecordTaskRepository taskRepository;

    public SystemApiController(FfmpegService ffmpegService, RecordingManager recordingManager,
                               RecordTaskRepository taskRepository) {
        this.ffmpegService = ffmpegService;
        this.recordingManager = recordingManager;
        this.taskRepository = taskRepository;
    }

    @GetMapping
    public SystemView system() {
        FfmpegService.Snapshot ffmpeg = ffmpegService.check();
        Path root = recordingManager.getRecordRoot();
        boolean writable = false;
        long free = 0;
        long total = 0;
        try {
            Files.createDirectories(root);
            writable = Files.isWritable(root);
            FileStore fileStore = Files.getFileStore(root);
            free = fileStore.getUsableSpace();
            total = fileStore.getTotalSpace();
        } catch (IOException ignored) {
            // 目录不可用时保持默认值，前端会给出提示
        }
        return new SystemView(
                ffmpeg.available(),
                ffmpeg.version(),
                ffmpeg.executable(),
                ffmpeg.error(),
                root.toString(),
                writable,
                free,
                total,
                taskRepository.count(),
                recordingManager.activeCount(),
                Instant.now());
    }
}
