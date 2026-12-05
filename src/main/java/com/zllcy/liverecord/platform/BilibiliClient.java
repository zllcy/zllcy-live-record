package com.zllcy.liverecord.platform;

import com.fasterxml.jackson.databind.JsonNode;
import com.zllcy.liverecord.config.AppProperties;
import com.zllcy.liverecord.domain.LiveStatus;
import com.zllcy.liverecord.domain.Platform;
import com.zllcy.liverecord.service.SettingsService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class BilibiliClient implements LivePlatformClient {

    private static final Logger log = LoggerFactory.getLogger(BilibiliClient.class);

    private static final String ROOM_INFO_URL = "https://api.live.bilibili.com/room/v1/Room/get_info?room_id=";
    private static final String MASTER_INFO_URL = "https://api.live.bilibili.com/live_user/v1/Master/info?uid=";
    private static final String PLAY_INFO_URL = "https://api.live.bilibili.com/xlive/web-room/v2/index/getRoomPlayInfo";
    private static final Duration NAME_CACHE_TTL = Duration.ofHours(6);
    private static final Duration EMPTY_NAME_CACHE_TTL = Duration.ofMinutes(10);

    private final HttpSupport http;
    private final AppProperties props;
    private final SettingsService settingsService;
    private final Map<Long, NameCache> nameCache = new ConcurrentHashMap<>();

    public BilibiliClient(HttpSupport http, AppProperties props, SettingsService settingsService) {
        this.http = http;
        this.props = props;
        this.settingsService = settingsService;
    }

    @Override
    public Platform platform() {
        return Platform.BILIBILI;
    }

    @Override
    public RoomInfo fetchRoomInfo(String roomId) {
        JsonNode root = http.getJson(ROOM_INFO_URL + encode(roomId), apiHeaders(roomId));
        if (root.path("code").asInt(-1) != 0) {
            String message = root.path("message").asText(root.path("msg").asText("未知错误"));
            throw new PlatformException("B站房间信息接口错误: " + message);
        }
        JsonNode data = root.path("data");
        long canonicalRoomId = data.path("room_id").asLong(0);
        int liveStatus = data.path("live_status").asInt(0);
        LiveStatus status = switch (liveStatus) {
            case 1 -> LiveStatus.LIVE;
            case 2 -> LiveStatus.ROUND;
            default -> LiveStatus.OFFLINE;
        };
        long uid = data.path("uid").asLong(0);
        String uname = uid > 0 ? fetchUname(uid) : "";
        String cover = firstNonBlank(
                data.path("user_cover").asText(""),
                data.path("keyframe").asText(""));
        return new RoomInfo(
                Platform.BILIBILI,
                canonicalRoomId > 0 ? Long.toString(canonicalRoomId) : roomId,
                status,
                data.path("title").asText(""),
                uname,
                cover);
    }

    @Override
    public StreamInfo fetchStream(String roomId, String quality) {
        int qn = parseQn(quality);
        String url = PLAY_INFO_URL + "?room_id=" + encode(roomId)
                + "&protocol=0,1&format=0,1,2&codec=0,1&qn=" + qn
                + "&platform=web&ptype=8&dolby=5&panorama=1";
        JsonNode root = http.getJson(url, apiHeaders(roomId));
        if (root.path("code").asInt(-1) != 0) {
            throw new PlatformException("B站取流接口错误: " + root.path("message").asText("未知错误"));
        }
        JsonNode playurl = root.path("data").path("playurl_info").path("playurl");
        if (playurl.isMissingNode() || playurl.isNull() || playurl.isEmpty()) {
            throw new PlatformException("未能获取 B 站直播流，直播间可能未开播或需要配置登录 Cookie");
        }

        Map<Integer, String> qnLabels = new HashMap<>();
        for (JsonNode desc : playurl.path("g_qn_desc")) {
            qnLabels.putIfAbsent(desc.path("qn").asInt(), desc.path("desc").asText(""));
        }

        Candidate best = null;
        for (JsonNode stream : playurl.path("stream")) {
            String protocol = stream.path("protocol_name").asText("");
            int protocolScore = switch (protocol) {
                case "http_stream" -> 30;
                case "http_hls" -> 20;
                default -> 0;
            };
            if (protocolScore == 0) {
                continue;
            }
            for (JsonNode format : stream.path("format")) {
                String formatName = format.path("format_name").asText("");
                int formatScore = switch (formatName) {
                    case "flv" -> 30;
                    case "ts" -> 20;
                    default -> 0;
                };
                String container = switch (formatName) {
                    case "flv" -> "flv";
                    case "ts" -> "mpegts";
                    default -> null;
                };
                if (container == null) {
                    continue;
                }
                for (JsonNode codec : format.path("codec")) {
                    String codecName = codec.path("codec_name").asText("");
                    int codecScore = switch (codecName) {
                        case "avc" -> 20;
                        case "hevc" -> 10;
                        default -> 0;
                    };
                    if (codecScore == 0) {
                        continue;
                    }
                    JsonNode urlInfos = codec.path("url_info");
                    if (!urlInfos.isArray() || urlInfos.isEmpty()) {
                        continue;
                    }
                    JsonNode urlInfo = urlInfos.get(0);
                    String streamUrl = joinUrl(
                            urlInfo.path("host").asText(""),
                            codec.path("base_url").asText(""),
                            urlInfo.path("extra").asText(""));
                    if (streamUrl.isBlank()) {
                        continue;
                    }
                    int currentQn = codec.path("current_qn").asInt(qn);
                    Candidate candidate = new Candidate(
                            codecScore,
                            protocolScore,
                            formatScore,
                            currentQn,
                            streamUrl,
                            container,
                            qnLabels.getOrDefault(currentQn, String.valueOf(currentQn)));
                    if (best == null || candidate.compareTo(best) > 0) {
                        best = candidate;
                    }
                }
            }
        }

        if (best == null) {
            throw new PlatformException("未能从 B 站返回数据中找到可用的直播流");
        }
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("User-Agent", props.getBilibili().getUserAgent());
        headers.put("Referer", "https://live.bilibili.com/" + roomId);
        headers.put("Origin", "https://live.bilibili.com");
        String cookie = settingsService.bilibiliCookie();
        if (cookie != null && !cookie.isBlank()) {
            headers.put("Cookie", cookie.trim());
        }
        log.debug("B站取流成功 room={} qn={} 实际清晰度={} 封装={}", roomId, qn, best.qualityLabel(), best.container());
        return new StreamInfo(best.url(), best.container(), best.qualityLabel(), headers);
    }

    private String fetchUname(long uid) {
        Instant now = Instant.now();
        NameCache cached = nameCache.get(uid);
        if (cached != null && cached.expiresAt().isAfter(now)) {
            return cached.name();
        }
        String name = "";
        try {
            JsonNode root = http.getJson(MASTER_INFO_URL + uid, apiHeaders(""));
            if (root.path("code").asInt(-1) == 0) {
                name = root.path("data").path("info").path("uname").asText("");
            }
        } catch (Exception e) {
            log.debug("获取 B 站主播昵称失败 uid={}: {}", uid, e.getMessage());
        }
        nameCache.put(uid, new NameCache(name, now.plus(name.isBlank() ? EMPTY_NAME_CACHE_TTL : NAME_CACHE_TTL)));
        return name;
    }

    private Map<String, String> apiHeaders(String roomId) {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("User-Agent", props.getBilibili().getUserAgent());
        headers.put("Accept", "application/json, text/plain, */*");
        headers.put("Accept-Language", "zh-CN,zh;q=0.9");
        headers.put("Referer", roomId == null || roomId.isBlank()
                ? "https://live.bilibili.com/"
                : "https://live.bilibili.com/" + roomId);
        headers.put("Origin", "https://live.bilibili.com");
        String cookie = settingsService.bilibiliCookie();
        if (cookie != null && !cookie.isBlank()) {
            headers.put("Cookie", cookie.trim());
        }
        return headers;
    }

    private static int parseQn(String quality) {
        try {
            return Integer.parseInt(quality);
        } catch (Exception e) {
            return 10000;
        }
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static String joinUrl(String host, String baseUrl, String extra) {
        if (host == null || host.isBlank() || baseUrl == null || baseUrl.isBlank()) {
            return "";
        }
        StringBuilder url = new StringBuilder(host).append(baseUrl);
        if (extra != null && !extra.isBlank()) {
            char last = url.charAt(url.length() - 1);
            if (extra.startsWith("?") || extra.startsWith("&")) {
                url.append(extra);
            } else if (last == '?' || last == '&') {
                url.append(extra);
            } else if (baseUrl.contains("?")) {
                url.append('&').append(extra);
            } else {
                url.append('?').append(extra);
            }
        }
        return url.toString();
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return "";
    }

    private record NameCache(String name, Instant expiresAt) {
    }

    private record Candidate(int codecScore, int protocolScore, int formatScore, int qn,
                             String url, String container, String qualityLabel) implements Comparable<Candidate> {

        @Override
        public int compareTo(Candidate other) {
            int result = Integer.compare(codecScore, other.codecScore);
            if (result != 0) {
                return result;
            }
            result = Integer.compare(protocolScore, other.protocolScore);
            if (result != 0) {
                return result;
            }
            result = Integer.compare(formatScore, other.formatScore);
            if (result != 0) {
                return result;
            }
            return Integer.compare(qn, other.qn);
        }
    }
}
