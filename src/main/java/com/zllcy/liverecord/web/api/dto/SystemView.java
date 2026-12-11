package com.zllcy.liverecord.web.api.dto;

import java.time.Instant;

public record SystemView(
        String version,
        boolean ffmpegAvailable,
        String ffmpegVersion,
        String ffmpegPath,
        String ffmpegError,
        String recordDir,
        boolean recordDirWritable,
        long diskFreeBytes,
        long diskTotalBytes,
        long taskCount,
        long recordingCount,
        Instant serverTime) {
}
