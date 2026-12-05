package com.zllcy.liverecord.web.api.dto;

import java.time.Instant;

public record FileView(
        Long id,
        Long taskId,
        String platform,
        String platformLabel,
        String roomId,
        String streamerName,
        String roomTitle,
        String fileName,
        String relativePath,
        long fileSize,
        Instant startedAt,
        Instant endedAt,
        Long durationSeconds,
        String status,
        String statusLabel,
        String errorMessage,
        boolean recording) {
}
