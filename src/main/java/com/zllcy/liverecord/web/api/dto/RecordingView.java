package com.zllcy.liverecord.web.api.dto;

import java.time.Instant;

/**
 * 正在进行的录制。
 */
public record RecordingView(
        Instant startedAt,
        long durationSeconds,
        long fileSize,
        String fileName,
        String relativePath) {
}
