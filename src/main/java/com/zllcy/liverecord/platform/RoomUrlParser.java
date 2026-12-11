package com.zllcy.liverecord.platform;

import com.zllcy.liverecord.config.AppProperties;
import com.zllcy.liverecord.domain.Platform;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 从用户输入中解析平台房间号，支持纯数字、完整链接、分享文案中的链接以及短链接。
 */
@Component
public class RoomUrlParser {

    private static final Pattern URL_PATTERN =
            Pattern.compile("https?://[^\\s\"'<>，。；;]+", Pattern.CASE_INSENSITIVE);
    private static final Pattern DIGITS = Pattern.compile("\\d{1,30}");
    private static final Pattern ROOM_ID = Pattern.compile("[A-Za-z0-9_]{1,64}");

    private final HttpSupport http;

    public RoomUrlParser(HttpSupport http) {
        this.http = http;
    }

    public String parse(Platform platform, String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("直播间链接或房间号不能为空");
        }
        String text = raw.trim();
        if (DIGITS.matcher(text).matches()) {
            return text;
        }
        // 虎牙支持 lpl 这类字母房间号
        if (platform == Platform.HUYA && ROOM_ID.matcher(text).matches()) {
            return text;
        }

        Matcher matcher = URL_PATTERN.matcher(text);
        String candidate;
        if (matcher.find()) {
            candidate = matcher.group();
        } else if (text.contains(".") && !text.contains(" ")) {
            candidate = "https://" + text;
        } else {
            throw new IllegalArgumentException("无法识别直播间，请粘贴直播间链接或输入房间号");
        }

        URI uri;
        try {
            uri = URI.create(candidate);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("无效的直播间地址: " + candidate);
        }
        return extract(platform, uri, 0);
    }

    private String extract(Platform platform, URI uri, int depth) {
        if (depth > 3) {
            throw new IllegalArgumentException("短链接跳转次数过多");
        }
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        String path = uri.getPath() == null ? "" : uri.getPath();

        switch (platform) {
            case BILIBILI -> {
                if (isHost(host, "b23.tv") || isHost(host, "bili2233.cn")) {
                    return follow(platform, uri, depth);
                }
                if (isHost(host, "bilibili.com")) {
                    String queryRoom = queryParam(uri.getRawQuery(), "room_id");
                    if (isDigits(queryRoom)) {
                        return queryRoom;
                    }
                    String fromPath = lastNumericSegment(path);
                    if (fromPath != null) {
                        return fromPath;
                    }
                }
                throw new IllegalArgumentException("无法从链接中识别 B 站直播间: " + uri);
            }
            case DOUYIN -> {
                if (isHost(host, "v.douyin.com") || isHost(host, "iesdouyin.com")) {
                    return follow(platform, uri, depth);
                }
                if (isHost(host, "douyin.com")) {
                    String webRid = queryParam(uri.getRawQuery(), "web_rid");
                    if (isDigits(webRid)) {
                        return webRid;
                    }
                    String fromPath = lastNumericSegment(path);
                    if (fromPath != null) {
                        return fromPath;
                    }
                }
                throw new IllegalArgumentException("无法从链接中识别抖音直播间: " + uri);
            }
            case DOUYU -> {
                if (isHost(host, "douyu.com")) {
                    String roomId = queryParam(uri.getRawQuery(), "rid");
                    if (isDigits(roomId)) {
                        return roomId;
                    }
                    String fromPath = lastNumericSegment(path);
                    if (fromPath != null) {
                        return fromPath;
                    }
                }
                throw new IllegalArgumentException("无法从链接中识别斗鱼直播间: " + uri);
            }
            case HUYA -> {
                if (isHost(host, "huya.com")) {
                    String roomId = firstMatching(
                            queryParam(uri.getRawQuery(), "roomid"),
                            queryParam(uri.getRawQuery(), "rid"));
                    if (roomId != null) {
                        return roomId;
                    }
                    String fromPath = lastRoomSegment(path);
                    if (fromPath != null) {
                        return fromPath;
                    }
                }
                throw new IllegalArgumentException("无法从链接中识别虎牙直播间: " + uri);
            }
        }
        throw new IllegalArgumentException("不支持的平台");
    }

    private String follow(Platform platform, URI uri, int depth) {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("User-Agent", AppProperties.DEFAULT_USER_AGENT);
        headers.put("Accept-Language", "zh-CN,zh;q=0.9");
        URI finalUri = http.resolveRedirect(uri.toString(), headers);
        return extract(platform, finalUri, depth + 1);
    }

    private static boolean isHost(String host, String domain) {
        return host.equals(domain) || host.endsWith("." + domain);
    }

    private static boolean isDigits(String value) {
        return value != null && DIGITS.matcher(value).matches();
    }

    private static String lastNumericSegment(String path) {
        String[] segments = path.split("/");
        for (int i = segments.length - 1; i >= 0; i--) {
            String segment = segments[i].trim();
            if (DIGITS.matcher(segment).matches()) {
                return segment;
            }
        }
        return null;
    }

    private static String lastRoomSegment(String path) {
        String[] segments = path.split("/");
        for (int i = segments.length - 1; i >= 0; i--) {
            String segment = segments[i].trim();
            if (ROOM_ID.matcher(segment).matches()) {
                return segment;
            }
        }
        return null;
    }

    private static String firstMatching(String... values) {
        for (String value : values) {
            if (value != null && ROOM_ID.matcher(value.trim()).matches()) {
                return value.trim();
            }
        }
        return null;
    }

    private static String queryParam(String rawQuery, String name) {
        if (rawQuery == null || rawQuery.isBlank()) {
            return null;
        }
        for (String pair : rawQuery.split("&")) {
            int equals = pair.indexOf('=');
            String key = equals >= 0 ? pair.substring(0, equals) : pair;
            if (!name.equals(key)) {
                continue;
            }
            String value = equals >= 0 ? pair.substring(equals + 1) : "";
            try {
                return URLDecoder.decode(value, StandardCharsets.UTF_8);
            } catch (IllegalArgumentException e) {
                return value;
            }
        }
        return null;
    }
}
