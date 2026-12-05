package com.zllcy.liverecord.platform;

import com.zllcy.liverecord.config.AppProperties;
import com.zllcy.liverecord.service.SettingsService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 抖音 Web 接口需要一个 ttwid Cookie，这里从直播首页自动抓取并缓存。
 */
@Component
public class DouyinCookieManager {

    private static final Logger log = LoggerFactory.getLogger(DouyinCookieManager.class);
    private static final Duration CACHE_TTL = Duration.ofHours(6);
    private static final String HOME_URL = "https://live.douyin.com/";

    private final AppProperties props;
    private final HttpSupport http;
    private final SettingsService settingsService;

    private volatile CacheEntry cached;

    public DouyinCookieManager(AppProperties props, HttpSupport http, SettingsService settingsService) {
        this.props = props;
        this.http = http;
        this.settingsService = settingsService;
    }

    public String cookieHeader() {
        String configured = settingsService.douyinCookie();
        if (configured != null && !configured.isBlank()) {
            return configured.trim();
        }
        CacheEntry entry = cached;
        if (entry != null && entry.fetchedAt().plus(CACHE_TTL).isAfter(Instant.now())) {
            return entry.cookie();
        }
        synchronized (this) {
            entry = cached;
            if (entry != null && entry.fetchedAt().plus(CACHE_TTL).isAfter(Instant.now())) {
                return entry.cookie();
            }
            String cookie = fetchTtwid();
            if (cookie != null && !cookie.isBlank()) {
                cached = new CacheEntry(cookie, Instant.now());
                return cookie;
            }
            return "";
        }
    }

    /**
     * 自动获取的 Cookie 失效时清空缓存；用户手动配置的 Cookie 不受影响。
     */
    public void invalidateAuto() {
        String configured = settingsService.douyinCookie();
        if (configured != null && !configured.isBlank()) {
            return;
        }
        cached = null;
    }

    private String fetchTtwid() {
        try {
            Map<String, String> headers = new LinkedHashMap<>();
            headers.put("User-Agent", props.getDouyin().getUserAgent());
            headers.put("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8");
            headers.put("Accept-Language", "zh-CN,zh;q=0.9");
            HttpResponse<String> response = http.getString(HOME_URL, headers);
            for (String setCookie : response.headers().allValues("set-cookie")) {
                if (setCookie == null) {
                    continue;
                }
                String trimmed = setCookie.trim();
                if (!trimmed.regionMatches(true, 0, "ttwid=", 0, 6)) {
                    continue;
                }
                int semicolon = trimmed.indexOf(';');
                String cookie = (semicolon >= 0 ? trimmed.substring(0, semicolon) : trimmed).trim();
                log.info("已自动获取抖音 ttwid Cookie");
                return cookie;
            }
            log.warn("抖音首页未返回 ttwid（HTTP {}）", response.statusCode());
        } catch (Exception e) {
            log.warn("自动获取抖音 ttwid 失败: {}", e.getMessage());
        }
        return null;
    }

    private record CacheEntry(String cookie, Instant fetchedAt) {
    }
}
