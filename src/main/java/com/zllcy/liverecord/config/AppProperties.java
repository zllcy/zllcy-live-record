package com.zllcy.liverecord.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.nio.file.Path;

/**
 * 应用配置。所有配置都可以通过环境变量覆盖，方便后续容器化部署。
 */
@ConfigurationProperties(prefix = "app")
public class AppProperties {

    public static final String DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    /** 数据目录，保存 tasks.json、settings.json 与预览缓存；录制文件直接扫描录制目录。 */
    private String dataDir = "./data";

    /** 录制文件根目录。 */
    private String recordDir = "./data/records";

    /** ffmpeg 可执行文件路径，可以写命令名（依赖 PATH）或绝对路径。 */
    private String ffmpegPath = "ffmpeg";

    private final MonitorOptions monitor = new MonitorOptions();
    private final BilibiliOptions bilibili = new BilibiliOptions();
    private final DouyinOptions douyin = new DouyinOptions();
    private final DouyuOptions douyu = new DouyuOptions();
    private final HuyaOptions huya = new HuyaOptions();
    private final RecordingOptions recording = new RecordingOptions();

    public String getDataDir() {
        return dataDir;
    }

    public void setDataDir(String dataDir) {
        this.dataDir = dataDir;
    }

    public Path dataDirPath() {
        return Path.of(dataDir).toAbsolutePath().normalize();
    }

    public String getRecordDir() {
        return recordDir;
    }

    public void setRecordDir(String recordDir) {
        this.recordDir = recordDir;
    }

    public String getFfmpegPath() {
        return ffmpegPath;
    }

    public void setFfmpegPath(String ffmpegPath) {
        this.ffmpegPath = ffmpegPath;
    }

    public MonitorOptions getMonitor() {
        return monitor;
    }

    public BilibiliOptions getBilibili() {
        return bilibili;
    }

    public DouyinOptions getDouyin() {
        return douyin;
    }

    public DouyuOptions getDouyu() {
        return douyu;
    }

    public HuyaOptions getHuya() {
        return huya;
    }

    public RecordingOptions getRecording() {
        return recording;
    }

    public static class MonitorOptions {
        /** 调度器扫描任务的间隔。 */
        private long scanIntervalMs = 5_000;
        /** 单个直播间两次状态检测之间的最小间隔。 */
        private long checkIntervalMs = 30_000;
        /** 自动录制启动失败后的重试冷却时间。 */
        private long autoStartCooldownMs = 30_000;
        /** 连续检测到几次未开播后才停止录制，避免接口抖动误停。 */
        private int offlineConfirmCount = 2;
        /** 同时检测的直播间数量上限。 */
        private int maxParallelChecks = 8;

        public long getScanIntervalMs() {
            return scanIntervalMs;
        }

        public void setScanIntervalMs(long scanIntervalMs) {
            this.scanIntervalMs = scanIntervalMs;
        }

        public long getCheckIntervalMs() {
            return checkIntervalMs;
        }

        public void setCheckIntervalMs(long checkIntervalMs) {
            this.checkIntervalMs = checkIntervalMs;
        }

        public long getAutoStartCooldownMs() {
            return autoStartCooldownMs;
        }

        public void setAutoStartCooldownMs(long autoStartCooldownMs) {
            this.autoStartCooldownMs = autoStartCooldownMs;
        }

        public int getOfflineConfirmCount() {
            return offlineConfirmCount;
        }

        public void setOfflineConfirmCount(int offlineConfirmCount) {
            this.offlineConfirmCount = offlineConfirmCount;
        }

        public int getMaxParallelChecks() {
            return maxParallelChecks;
        }

        public void setMaxParallelChecks(int maxParallelChecks) {
            this.maxParallelChecks = maxParallelChecks;
        }
    }

    public static class BilibiliOptions {
        /** B站登录 Cookie（建议只填写 SESSDATA），不填只能拿到较低清晰度。 */
        private String cookie = "";
        private String userAgent = DEFAULT_USER_AGENT;

        public String getCookie() {
            return cookie;
        }

        public void setCookie(String cookie) {
            this.cookie = cookie;
        }

        public String getUserAgent() {
            return userAgent;
        }

        public void setUserAgent(String userAgent) {
            this.userAgent = userAgent;
        }
    }

    public static class DouyinOptions {
        /** 手动指定的抖音 Cookie；为空时程序会自动获取 ttwid。 */
        private String cookie = "";
        private String userAgent = DEFAULT_USER_AGENT;

        public String getCookie() {
            return cookie;
        }

        public void setCookie(String cookie) {
            this.cookie = cookie;
        }

        public String getUserAgent() {
            return userAgent;
        }

        public void setUserAgent(String userAgent) {
            this.userAgent = userAgent;
        }
    }

    public static class DouyuOptions {
        /** 斗鱼登录 Cookie；匿名访问原画可能被降档。 */
        private String cookie = "";
        private String userAgent = DEFAULT_USER_AGENT;

        public String getCookie() {
            return cookie;
        }

        public void setCookie(String cookie) {
            this.cookie = cookie;
        }

        public String getUserAgent() {
            return userAgent;
        }

        public void setUserAgent(String userAgent) {
            this.userAgent = userAgent;
        }
    }

    public static class HuyaOptions {
        /** 虎牙 Cookie，通常不需要，遇到风控时可填写浏览器 Cookie。 */
        private String cookie = "";
        private String userAgent = DEFAULT_USER_AGENT;

        public String getCookie() {
            return cookie;
        }

        public void setCookie(String cookie) {
            this.cookie = cookie;
        }

        public String getUserAgent() {
            return userAgent;
        }

        public void setUserAgent(String userAgent) {
            this.userAgent = userAgent;
        }
    }

    public static class RecordingOptions {
        /** 停止录制时给 ffmpeg 优雅退出的等待时间。 */
        private long stopGraceMs = 8_000;

        public long getStopGraceMs() {
            return stopGraceMs;
        }

        public void setStopGraceMs(long stopGraceMs) {
            this.stopGraceMs = stopGraceMs;
        }
    }
}
