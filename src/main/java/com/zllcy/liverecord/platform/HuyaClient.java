package com.zllcy.liverecord.platform;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.json.JsonReadFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zllcy.liverecord.config.AppProperties;
import com.zllcy.liverecord.domain.LiveStatus;
import com.zllcy.liverecord.domain.Platform;
import com.zllcy.liverecord.service.SettingsService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.net.URLDecoder;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 虎牙直播间与取流实现。房间页中的 hyPlayerConfig 包含多档码率和 CDN 列表，
 * 这里按虎牙 Web 播放器的 anticode 规则生成带 wsSecret 的 FLV 地址。
 */
@Component
public class HuyaClient implements LivePlatformClient {

    private static final Logger log = LoggerFactory.getLogger(HuyaClient.class);

    private static final Pattern PLAYER_CONFIG =
            Pattern.compile("var\\s+hyPlayerConfig\\s*=\\s*(\\{.+?\\});", Pattern.DOTALL);
    private static final String ROOM_URL = "https://www.huya.com/";

    private final HttpSupport http;
    private final AppProperties props;
    private final SettingsService settingsService;
    private final ObjectMapper lenientMapper;

    public HuyaClient(HttpSupport http, AppProperties props, SettingsService settingsService) {
        this.http = http;
        this.props = props;
        this.settingsService = settingsService;
        JsonFactory factory = JsonFactory.builder()
                .enable(JsonReadFeature.ALLOW_UNQUOTED_FIELD_NAMES)
                .enable(JsonReadFeature.ALLOW_SINGLE_QUOTES)
                .enable(JsonReadFeature.ALLOW_TRAILING_COMMA)
                .build();
        this.lenientMapper = new ObjectMapper(factory);
    }

    @Override
    public Platform platform() {
        return Platform.HUYA;
    }

    @Override
    public RoomInfo fetchRoomInfo(String roomId) {
        JsonNode stream = loadConfig(roomId).path("stream");
        JsonNode multi = stream.path("vMultiStreamInfo");
        JsonNode data = stream.path("data").path(0);
        JsonNode info = data.path("gameLiveInfo");
        JsonNode streams = data.path("gameStreamInfoList");
        boolean living = multi.isArray() && !multi.isEmpty()
                && streams.isArray() && !streams.isEmpty();

        String canonicalRoomId = info.path("profileRoom").asText("");
        if (canonicalRoomId.isBlank() || "0".equals(canonicalRoomId)) {
            canonicalRoomId = roomId;
        }
        String title = firstNonBlank(
                info.path("introduction").asText(""),
                info.path("roomName").asText(""));
        String cover = firstNonBlank(
                info.path("screenshot").asText(""),
                info.path("avatar180").asText(""));
        return new RoomInfo(
                Platform.HUYA,
                canonicalRoomId,
                living ? LiveStatus.LIVE : LiveStatus.OFFLINE,
                title,
                info.path("nick").asText(""),
                cover);
    }

    @Override
    public StreamInfo fetchStream(String roomId, String quality) {
        JsonNode stream = loadConfig(roomId).path("stream");
        JsonNode multi = stream.path("vMultiStreamInfo");
        JsonNode data = stream.path("data").path(0);
        JsonNode streams = data.path("gameStreamInfoList");
        if (!multi.isArray() || multi.isEmpty() || !streams.isArray() || streams.isEmpty()) {
            throw new PlatformException("虎牙直播间当前未开播");
        }

        int requested = parseQuality(quality);
        JsonNode source = chooseSource(streams);
        String streamName = source.path("sStreamName").asText("");
        if (requested == -1) {
            // 真原画需要去掉 imgplus 后缀，和虎牙 Web 播放器保持一致
            streamName = streamName.replace("-imgplus", "");
        }
        String url = signedUrl(source, streamName);
        if (requested > 0) {
            url = url + (url.contains("?") ? "&" : "?") + "ratio=" + requested;
        }

        Map<String, String> headers = headers(roomId);
        String label = qualityLabel(multi, requested);
        log.debug("虎牙取流成功 room={} 清晰度={} CDN={}", roomId, label,
                source.path("sCdnType").asText(""));
        return new StreamInfo(url, "flv", label, headers);
    }

    private JsonNode loadConfig(String roomId) {
        HttpResponse<String> response = http.getString(ROOM_URL + roomId, headers(roomId));
        if (response.statusCode() >= 400) {
            throw new PlatformException("虎牙直播间页面请求失败 (HTTP " + response.statusCode() + ")");
        }
        String html = response.body() == null ? "" : response.body();
        Matcher matcher = PLAYER_CONFIG.matcher(html);
        if (!matcher.find()) {
            throw new PlatformException("虎牙直播间不存在或页面结构已变化: " + roomId);
        }
        try {
            return lenientMapper.readTree(matcher.group(1));
        } catch (JsonProcessingException e) {
            throw new PlatformException("虎牙直播间配置解析失败: " + e.getOriginalMessage());
        }
    }

    private JsonNode chooseSource(JsonNode streams) {
        JsonNode fallback = null;
        for (JsonNode item : streams) {
            if (item.path("sFlvUrl").asText("").isBlank()
                    || item.path("sFlvAntiCode").asText("").isBlank()) {
                continue;
            }
            if (fallback == null) {
                fallback = item;
            }
            if ("TX".equalsIgnoreCase(item.path("sCdnType").asText(""))) {
                return item;
            }
        }
        if (fallback != null) {
            return fallback;
        }
        throw new PlatformException("未能从虎牙返回数据中找到可用的直播流");
    }

    /**
     * 按虎牙播放器算法生成带 wsSecret 的地址。sFlvAntiCode 中的 fm 是
     * Base64 编码的签名模板，其中 $0-$3 分别替换为 uid、流名、seqid 和 wsTime。
     */
    private String signedUrl(JsonNode source, String streamName) {
        String baseUrl = source.path("sFlvUrl").asText("");
        String suffix = source.path("sFlvUrlSuffix").asText("flv");
        String antiCode = source.path("sFlvAntiCode").asText("");
        String base = baseUrl + "/" + streamName + "." + suffix;
        if (antiCode.isBlank()) {
            return base;
        }

        String fm = "";
        String wsTime = "";
        String ctype = "huya_live";
        List<String> others = new ArrayList<>();
        for (String pair : antiCode.split("&")) {
            int equals = pair.indexOf('=');
            if (equals < 0) {
                continue;
            }
            String key = pair.substring(0, equals);
            String value = pair.substring(equals + 1);
            switch (key) {
                case "fm" -> fm = decodeFm(value);
                case "wsTime" -> wsTime = value;
                case "ctype" -> ctype = value;
                case "wsSecret" -> {
                    // wsSecret 由下面的签名重新计算
                }
                default -> others.add(pair);
            }
        }
        if (fm.isBlank()) {
            return base + "?" + antiCode;
        }

        long uid = System.currentTimeMillis();
        long seqId = uid + System.currentTimeMillis();
        String seqHash = md5(seqId + "|" + ctype + "|100");
        String template = fm
                .replace("$0", Long.toString(uid))
                .replace("$1", streamName)
                .replace("$2", seqHash)
                .replace("$3", wsTime);
        String secret = md5(template);

        StringBuilder query = new StringBuilder();
        query.append("wsSecret=").append(secret)
                .append("&wsTime=").append(wsTime)
                .append("&seqid=").append(seqId)
                .append("&ctype=").append(ctype)
                .append("&ver=1");
        for (String other : others) {
            query.append('&').append(other);
        }
        query.append("&codec=264")
                .append("&sdkPcdn=1_1&u=").append(uid)
                .append("&t=100&sv=2401040319&sdk_sid=").append(System.currentTimeMillis());
        return base + "?" + query;
    }

    private static String decodeFm(String value) {
        // JS 使用 decodeURI 后 atob；这里避免把 Base64 中的 + 当成空格
        String decoded = URLDecoder.decode(value.replace("+", "%2B"), StandardCharsets.UTF_8);
        try {
            return new String(Base64.getDecoder().decode(decoded), StandardCharsets.ISO_8859_1);
        } catch (IllegalArgumentException e) {
            return "";
        }
    }

    private String qualityLabel(JsonNode multi, int requested) {
        if (requested == -1) {
            return "真原画";
        }
        for (JsonNode item : multi) {
            if (item.path("iBitRate").asInt(Integer.MIN_VALUE) == requested) {
                String name = item.path("sDisplayName").asText("");
                if (!name.isBlank()) {
                    return name;
                }
            }
        }
        if (requested == 0) {
            return "原画";
        }
        return Platform.HUYA.qualityLabel(Integer.toString(requested));
    }

    private Map<String, String> headers(String roomId) {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("User-Agent", props.getHuya().getUserAgent());
        headers.put("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8");
        headers.put("Accept-Language", "zh-CN,zh;q=0.9");
        headers.put("Referer", "https://www.huya.com/" + roomId);
        String cookie = settingsService.huyaCookie();
        if (cookie != null && !cookie.isBlank()) {
            headers.put("Cookie", cookie.trim());
        }
        return headers;
    }

    private static int parseQuality(String quality) {
        try {
            return Integer.parseInt(quality);
        } catch (Exception e) {
            return 0;
        }
    }

    private static String md5(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("MD5");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("当前 JDK 不支持 MD5", e);
        }
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return "";
    }
}
