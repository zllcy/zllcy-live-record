package com.zllcy.liverecord.service;

import com.zllcy.liverecord.domain.Platform;

import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 录制文件名模板：把占位符替换为实际值，并清理 Windows 不允许的字符。
 */
public final class RecordingFileNames {

    public static final String DEFAULT_TEMPLATE = "{主播名称}-{日期}-{时间}";

    private static final int MAX_BASE_LENGTH = 120;
    private static final Pattern TOKEN = Pattern.compile("\\{([^{}]+)}");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HHmmss");

    private RecordingFileNames() {
    }

    /** 空白模板回退到默认模板。 */
    public static String effectiveTemplate(String template) {
        return template == null || template.isBlank() ? DEFAULT_TEMPLATE : template.trim();
    }

    /** 校验模板中的占位符是否受支持，不合法时抛出带中文提示的异常。 */
    public static void validateTemplate(String template) {
        if (template == null || template.isBlank()) {
            return;
        }
        Matcher matcher = TOKEN.matcher(template);
        while (matcher.find()) {
            String token = matcher.group(1).trim();
            if (tokenValue(token, "", "", null, ZonedDateTime.now()) == null) {
                throw new IllegalArgumentException("文件名格式包含不支持的占位符：{" + token
                        + "}。可用：{主播名称}、{日期}、{时间}、{房间号}、{平台}");
            }
        }
    }

    public static String resolve(String template, String streamerName, String roomId,
                                 Platform platform, ZonedDateTime startedAt) {
        String effective = effectiveTemplate(template);
        Matcher matcher = TOKEN.matcher(effective);
        StringBuilder result = new StringBuilder();
        while (matcher.find()) {
            String token = matcher.group(1).trim();
            String value = tokenValue(token, streamerName, roomId, platform, startedAt);
            if (value == null) {
                throw new IllegalArgumentException("文件名格式包含不支持的占位符：{" + token + "}");
            }
            matcher.appendReplacement(result, Matcher.quoteReplacement(value));
        }
        matcher.appendTail(result);
        return sanitizeFileName(result.toString());
    }

    private static String tokenValue(String token, String streamerName, String roomId,
                                     Platform platform, ZonedDateTime startedAt) {
        return switch (token) {
            case "主播名称", "主播", "streamer" -> firstNonBlank(streamerName, "未知主播");
            case "日期", "date" -> DATE.format(startedAt);
            case "时间", "time" -> TIME.format(startedAt);
            case "房间号", "room" -> firstNonBlank(roomId, "unknown");
            case "平台", "platform" -> platform == null ? "" : platform.getLabel();
            default -> null;
        };
    }

    private static String sanitizeFileName(String value) {
        String result = value == null ? "" : value
                .replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_")
                .replaceAll("\\s+", " ")
                .trim()
                .replaceAll("[. ]+$", "");
        if (result.codePointCount(0, result.length()) > MAX_BASE_LENGTH) {
            int end = result.offsetByCodePoints(0, MAX_BASE_LENGTH);
            result = result.substring(0, end).trim().replaceAll("[. ]+$", "");
        }
        if (result.isBlank() || ".".equals(result) || "..".equals(result)) {
            return "recording";
        }
        return result;
    }

    private static String firstNonBlank(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }
}
