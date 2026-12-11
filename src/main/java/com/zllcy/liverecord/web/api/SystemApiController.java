package com.zllcy.liverecord.web.api;

import com.zllcy.liverecord.repository.RecordTaskRepository;
import com.zllcy.liverecord.service.FfmpegService;
import com.zllcy.liverecord.service.RecordingManager;
import com.zllcy.liverecord.web.api.dto.SystemView;
import org.springframework.boot.info.BuildProperties;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.file.FileStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Optional;

@RestController
@RequestMapping("/api/system")
public class SystemApiController {

    private final FfmpegService ffmpegService;
    private final RecordingManager recordingManager;
    private final RecordTaskRepository taskRepository;
    /** 打包时由 spring-boot-maven-plugin 的 build-info 生成，IDE 直接运行时可能不存在。 */
    private final Optional<BuildProperties> buildProperties;

    public SystemApiController(FfmpegService ffmpegService, RecordingManager recordingManager,
                               RecordTaskRepository taskRepository,
                               Optional<BuildProperties> buildProperties) {
        this.ffmpegService = ffmpegService;
        this.recordingManager = recordingManager;
        this.taskRepository = taskRepository;
        this.buildProperties = buildProperties;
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
        String version = buildProperties.map(BuildProperties::getVersion).orElse("dev");
        return new SystemView(
                version,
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
