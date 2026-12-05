package com.zllcy.liverecord.domain;

import java.util.Locale;

/**
 * 录制文件输出格式。AUTO 表示沿用直播流本身的封装（FLV 或 TS）。
 */
public enum OutputFormat {

    AUTO("auto", "跟随直播流", null, null),
    MP4("mp4", "MP4", ".mp4", "mp4"),
    FLV("flv", "FLV", ".flv", "flv"),
    TS("ts", "TS", ".ts", "mpegts");

    private final String value;
    private final String label;
    private final String extension;
    private final String ffmpegFormat;

    OutputFormat(String value, String label, String extension, String ffmpegFormat) {
        this.value = value;
        this.label = label;
        this.extension = extension;
        this.ffmpegFormat = ffmpegFormat;
    }

    public String getValue() {
        return value;
    }

    public String getLabel() {
        return label;
    }

    public String getExtension() {
        return extension;
    }

    public String getFfmpegFormat() {
        return ffmpegFormat;
    }

    public static OutputFormat from(String raw) {
        if (raw == null || raw.isBlank()) {
            return AUTO;
        }
        String text = raw.trim().toLowerCase(Locale.ROOT);
        for (OutputFormat format : values()) {
            if (format.value.equals(text) || format.name().toLowerCase(Locale.ROOT).equals(text)) {
                return format;
            }
        }
        throw new IllegalArgumentException("不支持的录制格式: " + raw);
    }
}
