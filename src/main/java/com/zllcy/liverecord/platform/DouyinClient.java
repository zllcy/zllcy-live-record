package com.zllcy.liverecord.platform;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zllcy.liverecord.config.AppProperties;
import com.zllcy.liverecord.domain.LiveStatus;
import com.zllcy.liverecord.domain.Platform;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Component
public class DouyinClient implements LivePlatformClient {

    private static final Logger log = LoggerFactory.getLogger(DouyinClient.class);

    private static final String ENTER_URL = "https://live.douyin.com/webcast/room/web/enter/";
    private static final String ENTER_PARAMS = "aid=6383&app_name=douyin_web&live_id=1"
            + "&device_platform=web&language=zh-CN&enter_from=web_live&cookie_enabled=true"
            + "&screen_width=1920&screen_height=1080&browser_language=zh-CN"
            + "&browser_platform=Win32&browser_name=Chrome&browser_version=131.0.0.0";

    private final HttpSupport http;
    private final AppProperties props;
    private final DouyinCookieManager cookieManager;
    private final ObjectMapper objectMapper;

    public DouyinClient(HttpSupport http, AppProperties props,
                        DouyinCookieManager cookieManager, ObjectMapper objectMapper) {
        this.http = http;
        this.props = props;
        this.cookieManager = cookieManager;
        this.objectMapper = objectMapper;
    }

    @Override
    public Platform platform() {
        return Platform.DOUYIN;
    }

    @Override
    public RoomInfo fetchRoomInfo(String webRid) {
        JsonNode root = enter(webRid);
        JsonNode data = root.path("data");
        JsonNode rooms = data.path("data");
        if (!rooms.isArray() || rooms.isEmpty()) {
            throw new PlatformException("抖音直播间不存在或未返回房间数据");
        }
        JsonNode room = rooms.get(0);
        int status = room.path("status").asInt(0);
        JsonNode user = data.path("user");
        String cover = firstUrl(room.path("cover"));
        if (cover.isBlank()) {
            cover = firstUrl(user.path("avatar_thumb"));
        }
        return new RoomInfo(
                Platform.DOUYIN,
                webRid,
                status == 2 ? LiveStatus.LIVE : LiveStatus.OFFLINE,
                room.path("title").asText(""),
                user.path("nickname").asText(""),
                cover);
    }

    @Override
    public StreamInfo fetchStream(String webRid, String quality) {
        JsonNode root = enter(webRid);
        JsonNode rooms = root.path("data").path("data");
        if (!rooms.isArray() || rooms.isEmpty()) {
            throw new PlatformException("抖音直播间不存在或未返回房间数据");
        }
        JsonNode room = rooms.get(0);
        if (room.path("status").asInt(0) != 2) {
            throw new PlatformException("抖音直播间当前未开播");
        }

        JsonNode streamUrl = room.path("stream_url");
        List<StreamCandidate> candidates = new ArrayList<>();
        parseSdkStream(streamUrl, candidates);
        parsePullMap(streamUrl.path("flv_pull_url"), "flv", candidates);
        parsePullMap(streamUrl.path("hls_pull_url_map"), "mpegts", candidates);
        if (candidates.isEmpty()) {
            throw new PlatformException("未能获取抖音直播流地址，可能需要配置 Cookie");
        }

        String requested = normalizeQuality(quality);
        StreamCandidate chosen = choose(candidates, requested);
        if (chosen == null) {
            throw new PlatformException("未能选择可用的抖音直播流");
        }

        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("User-Agent", props.getDouyin().getUserAgent());
        headers.put("Referer", "https://live.douyin.com/");
        headers.put("Origin", "https://live.douyin.com");
        String cookie = cookieManager.cookieHeader();
        if (cookie != null && !cookie.isBlank()) {
            headers.put("Cookie", cookie);
        }
        log.debug("抖音取流成功 room={} 清晰度={} 封装={}", webRid, chosen.label(), chosen.container());
        return new StreamInfo(chosen.url(), chosen.container(), chosen.label(), headers);
    }

    private JsonNode enter(String webRid) {
        String url = ENTER_URL + "?" + ENTER_PARAMS + "&web_rid=" + encode(webRid);
        PlatformException lastError = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            String cookie = cookieManager.cookieHeader();
            try {
                JsonNode root = http.getJson(url, headers(webRid, cookie));
                int statusCode = root.path("status_code").asInt(0);
                if (statusCode == 0) {
                    return root;
                }
                String message = root.path("data").path("message").asText(root.path("message").asText(""));
                lastError = new PlatformException("抖音接口错误 " + statusCode
                        + (message.isBlank() ? "" : ": " + message));
                cookieManager.invalidateAuto();
            } catch (PlatformException e) {
                lastError = e;
                cookieManager.invalidateAuto();
            }
        }
        throw lastError != null ? lastError : new PlatformException("抖音接口请求失败");
    }

    private Map<String, String> headers(String webRid, String cookie) {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("User-Agent", props.getDouyin().getUserAgent());
        headers.put("Accept", "application/json, text/plain, */*");
        headers.put("Accept-Language", "zh-CN,zh;q=0.9");
        headers.put("Referer", "https://live.douyin.com/" + webRid);
        headers.put("Origin", "https://live.douyin.com");
        if (cookie != null && !cookie.isBlank()) {
            headers.put("Cookie", cookie);
        }
        return headers;
    }

    private void parseSdkStream(JsonNode streamUrl, List<StreamCandidate> candidates) {
        JsonNode sdkNode = streamUrl.path("live_core_sdk_data").path("pull_data").path("stream_data");
        if (!sdkNode.isTextual() || sdkNode.asText("").isBlank()) {
            return;
        }
        JsonNode sdk;
        try {
            sdk = objectMapper.readTree(sdkNode.asText());
        } catch (Exception e) {
            log.debug("解析抖音 stream_data 失败: {}", e.getMessage());
            return;
        }
        JsonNode data = sdk.path("data");
        if (!data.isObject()) {
            data = sdk;
        }
        if (!data.isObject()) {
            return;
        }
        Iterator<Map.Entry<String, JsonNode>> fields = data.fields();
        int order = 0;
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> field = fields.next();
            JsonNode entry = field.getValue();
            if (!entry.isObject()) {
                order++;
                continue;
            }
            JsonNode main = entry.path("main").isObject() ? entry.path("main") : entry;
            String flv = firstNonBlank(
                    main.path("flv").asText(""),
                    main.path("flv_https").asText(""),
                    entry.path("flv").asText(""));
            String hls = firstNonBlank(
                    main.path("hls").asText(""),
                    main.path("hls_https").asText(""),
                    entry.path("hls").asText(""));
            String quality = normalizeQualityKey(field.getKey());
            if (!flv.isBlank()) {
                candidates.add(new StreamCandidate(quality, qualityLabel(quality), flv, "flv", order));
            }
            if (!hls.isBlank()) {
                candidates.add(new StreamCandidate(quality, qualityLabel(quality), hls, "mpegts", order + 100));
            }
            order++;
        }
    }

    private void parsePullMap(JsonNode node, String container, List<StreamCandidate> candidates) {
        if (node.isTextual()) {
            try {
                node = objectMapper.readTree(node.asText());
            } catch (Exception e) {
                return;
            }
        }
        if (!node.isObject()) {
            return;
        }
        Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> field = fields.next();
            JsonNode value = field.getValue();
            String url = value.isTextual() ? value.asText("") : value.path("url").asText("");
            if (url.isBlank()) {
                continue;
            }
            String quality = normalizeQualityKey(field.getKey());
            candidates.add(new StreamCandidate(quality, qualityLabel(quality), url, container, 500));
        }
    }

    private StreamCandidate choose(List<StreamCandidate> candidates, String requested) {
        Comparator<StreamCandidate> comparator = Comparator
                .comparingInt((StreamCandidate candidate) -> candidate.quality().equals(requested) ? 1 : 0)
                .thenComparingInt(candidate -> qualityRank(candidate.quality()))
                .thenComparingInt(candidate -> "flv".equals(candidate.container()) ? 1 : 0)
                .thenComparingInt(candidate -> -candidate.order());
        return candidates.stream().max(comparator).orElse(null);
    }

    private static int qualityRank(String quality) {
        return switch (quality) {
            case "origin" -> 3;
            case "hd" -> 2;
            case "sd" -> 1;
            default -> 0;
        };
    }

    private static String normalizeQuality(String quality) {
        if (quality == null) {
            return "origin";
        }
        String value = quality.trim().toLowerCase(Locale.ROOT);
        return switch (value) {
            case "origin", "hd", "sd" -> value;
            default -> "origin";
        };
    }

    private static String normalizeQualityKey(String key) {
        if (key == null || key.isBlank()) {
            return "";
        }
        String upper = key.toUpperCase(Locale.ROOT);
        if (upper.contains("FULL_HD") || upper.equals("ORIGIN") || upper.equals("UHD")) {
            return "origin";
        }
        if (upper.startsWith("HD")) {
            return "hd";
        }
        if (upper.startsWith("SD") || upper.startsWith("LD")) {
            return "sd";
        }
        return key.toLowerCase(Locale.ROOT);
    }

    private static String qualityLabel(String quality) {
        return switch (quality) {
            case "origin" -> "原画";
            case "hd" -> "高清";
            case "sd" -> "标清";
            default -> quality;
        };
    }

    private static String firstUrl(JsonNode imageNode) {
        JsonNode urls = imageNode.path("url_list");
        if (urls.isArray()) {
            for (JsonNode url : urls) {
                if (url.isTextual() && !url.asText().isBlank()) {
                    return url.asText();
                }
            }
        }
        return "";
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return "";
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private record StreamCandidate(String quality, String label, String url, String container, int order) {
    }
}
