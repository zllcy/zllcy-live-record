package com.zllcy.liverecord.web.api.dto;

import java.time.Instant;

/**
 * 录制文件视图。所有字段都来自磁盘上的实际文件和目录结构，不依赖 JSON 索引。
 */
public record FileView(
        /** 相对路径的 Base64URL 编码，移动或重命名文件后会变化。 */
        String id,
        String platform,
        String platformLabel,
        String streamerName,
        /** 相对录制根目录的父目录，例如 bilibili/主播名。 */
        String folder,
        String fileName,
        String relativePath,
        long fileSize,
        Instant startedAt,
        Instant endedAt,
        Long durationSeconds,
        String status,
        String statusLabel,
        boolean recording) {
}
