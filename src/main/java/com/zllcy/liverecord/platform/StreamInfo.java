package com.zllcy.liverecord.platform;

import java.util.Map;

/**
 * 可直接交给 ffmpeg 录制的直播流。
 *
 * @param container 输出封装格式：flv 或 mpegts
 * @param headers   拉流需要的 HTTP 头（User-Agent、Referer、Cookie 等）
 */
public record StreamInfo(String url, String container, String qualityLabel, Map<String, String> headers) {

    public StreamInfo {
        headers = headers == null ? Map.of() : Map.copyOf(headers);
    }

    public String fileExtension() {
        return "mpegts".equalsIgnoreCase(container) ? ".ts" : ".flv";
    }

    public String ffmpegFormat() {
        return "mpegts".equalsIgnoreCase(container) ? "mpegts" : "flv";
    }
}
