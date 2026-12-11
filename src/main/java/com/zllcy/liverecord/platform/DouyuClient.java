package com.zllcy.liverecord.platform;

import com.fasterxml.jackson.databind.JsonNode;
import com.zllcy.liverecord.config.AppProperties;
import com.zllcy.liverecord.domain.LiveStatus;
import com.zllcy.liverecord.domain.Platform;
import com.zllcy.liverecord.service.SettingsService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 斗鱼直播间与取流实现。取流使用 Web 端 getH5PlayV1 接口，
 * 按斗鱼页面相同的 MD5 规则生成 auth，不依赖浏览器脚本。
 */
@Component
public class DouyuClient implements LivePlatformClient {

    private static final Logger log = LoggerFactory.getLogger(DouyuClient.class);

    private static final String ROOM_INFO_URL = "https://www.douyu.com/betard/";
    private static final String ENCRYPTION_URL =
            "https://www.douyu.com/wgapi/livenc/liveweb/websec/getEncryption?did=";
    private static final String PLAY_URL = "https://www.douyu.com/lapi/live/getH5PlayV1/";
    private static final String DEFAULT_DID = "10000000000000000000000000001501";

    private final HttpSupport http;
    private final AppProperties props;
    private final SettingsService settingsService;

    public DouyuClient(HttpSupport http, AppProperties props, SettingsService settingsService) {
        this.http = http;
        this.props = props;
        this.settingsService = settingsService;
    }

    @Override
    public Platform platform() {
        return Platform.DOUYU;
    }

    @Override
    public RoomInfo fetchRoomInfo(String roomId) {
        HttpResponse<String> response = http.getString(ROOM_INFO_URL + roomId, headers(roomId));
        String body = response.body() == null ? "" : response.body().trim();
        if (response.statusCode() >= 400 || !body.startsWith("{")) {
            throw new PlatformException("斗鱼直播间不存在或已关闭: " + roomId);
        }

        JsonNode root = http.parseJson(body);
        JsonNode room = root.path("room");
        if (room.isMissingNode() || room.isNull() || room.isEmpty()) {
            throw new PlatformException("斗鱼直播间不存在或未返回房间数据");
        }

        String canonicalRoomId = room.path("room_id").asText(roomId);
        boolean living = room.path("show_status").asInt(0) == 1
                && room.path("videoLoop").asInt(0) != 1;
        String cover = firstNonBlank(
                room.path("room_pic").asText(""),
                room.path("owner_avatar").asText(""));
        return new RoomInfo(
                Platform.DOUYU,
                canonicalRoomId.isBlank() ? roomId : canonicalRoomId,
                living ? LiveStatus.LIVE : LiveStatus.OFFLINE,
                room.path("room_name").asText(""),
                room.path("nickname").asText(""),
                cover);
    }

    @Override
    public StreamInfo fetchStream(String roomId, String quality) {
        int requestedRate = parseRate(quality);
        String did = didFromCookie(settingsService.douyuCookie());

        JsonNode encryption = http.getJson(ENCRYPTION_URL + did, headers(roomId));
        if (encryption.path("error").asInt(-1) != 0) {
            throw new PlatformException("斗鱼获取加密参数失败: "
                    + encryption.path("msg").asText("未知错误"));
        }
        JsonNode enc = encryption.path("data");
        String key = enc.path("key").asText("");
        String seed = enc.path("rand_str").asText("");
        String encData = enc.path("enc_data").asText("");
        if (key.isBlank() || seed.isBlank() || encData.isBlank()) {
            throw new PlatformException("斗鱼加密参数不完整，请稍后重试");
        }

        long timestamp = Instant.now().getEpochSecond();
        int encTime = Math.max(0, enc.path("enc_time").asInt(0));
        for (int i = 0; i < encTime; i++) {
            seed = md5(seed + key);
        }
        String authInput = enc.path("is_special").asInt(0) == 1 ? "" : roomId + timestamp;
        String auth = md5(seed + key + authInput);

        Map<String, String> form = new LinkedHashMap<>();
        form.put("enc_data", encData);
        form.put("tt", Long.toString(timestamp));
        form.put("did", did);
        form.put("auth", auth);
        form.put("cdn", "");
        form.put("rate", Integer.toString(requestedRate));
        form.put("hevc", "0");
        form.put("fa", "0");
        form.put("ive", "0");

        JsonNode root = http.postForm(PLAY_URL + roomId, form, headers(roomId));
        int error = root.path("error").asInt(-1);
        if (error != 0) {
            String message = root.path("msg").asText(root.path("message").asText("未知错误"));
            if (error == -3 || error == -4 || error == -5) {
                throw new PlatformException("斗鱼直播间当前未开播: " + message);
            }
            throw new PlatformException("斗鱼取流失败 (" + error + "): " + message);
        }

        JsonNode data = root.path("data");
        String streamUrl = joinStreamUrl(
                data.path("rtmp_url").asText(""),
                data.path("rtmp_live").asText(""));
        if (streamUrl.isBlank()) {
            throw new PlatformException("未能获取斗鱼直播流，可能需要配置登录 Cookie");
        }

        int actualRate = data.path("rate").asInt(requestedRate);
        String label = rateLabel(data, actualRate);
        log.debug("斗鱼取流成功 room={} 请求清晰度={} 实际清晰度={}",
                roomId, requestedRate, actualRate);

        Map<String, String> headers = headers(roomId);
        headers.put("Origin", "https://www.douyu.com");
        return new StreamInfo(streamUrl, "flv", label, headers);
    }

    private String rateLabel(JsonNode data, int actualRate) {
        if (data.path("rateSwitch").asInt(0) != 1) {
            return "原画";
        }
        for (JsonNode rate : data.path("multirates")) {
            if (rate.path("rate").asInt(Integer.MIN_VALUE) == actualRate) {
                String name = rate.path("name").asText("");
                if (!name.isBlank()) {
                    return name;
                }
            }
        }
        return Platform.DOUYU.qualityLabel(Integer.toString(actualRate));
    }

    private Map<String, String> headers(String roomId) {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("User-Agent", props.getDouyu().getUserAgent());
        headers.put("Accept", "application/json, text/plain, */*");
        headers.put("Accept-Language", "zh-CN,zh;q=0.9");
        headers.put("Referer", "https://www.douyu.com/" + roomId);
        String cookie = settingsService.douyuCookie();
        if (cookie != null && !cookie.isBlank()) {
            headers.put("Cookie", cookie.trim());
        }
        return headers;
    }

    private static int parseRate(String quality) {
        try {
            return Integer.parseInt(quality);
        } catch (Exception e) {
            return 0;
        }
    }

    private static String didFromCookie(String cookie) {
        if (cookie != null) {
            for (String part : cookie.split(";")) {
                String value = part.trim();
                if (value.startsWith("dy_did=")) {
                    String did = value.substring("dy_did=".length()).trim();
                    if (!did.isBlank()) {
                        return did;
                    }
                }
            }
        }
        return DEFAULT_DID;
    }

    private static String joinStreamUrl(String base, String path) {
        if (base == null) {
            base = "";
        }
        if (path == null) {
            path = "";
        }
        base = base.trim();
        path = path.trim();
        if (path.startsWith("http://") || path.startsWith("https://") || path.startsWith("rtmp://")) {
            return path;
        }
        if (base.isBlank() || path.isBlank()) {
            return "";
        }
        if (base.endsWith("/") && path.startsWith("/")) {
            return base + path.substring(1);
        }
        if (!base.endsWith("/") && !path.startsWith("/")) {
            return base + "/" + path;
        }
        return base + path;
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
