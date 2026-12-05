package com.zllcy.liverecord.web.api.dto;

import java.time.Instant;

public record TaskView(
        Long id,
        String platform,
        String platformLabel,
        String roomId,
        String name,
        String remark,
        String displayName,
        String quality,
        String qualityLabel,
        boolean autoRecord,
        boolean enabled,
        String liveStatus,
        String liveStatusLabel,
        String title,
        String streamerName,
        String coverUrl,
        Instant lastCheckedAt,
        String lastError,
        Instant createdAt,
        RecordingView recording) {
}
