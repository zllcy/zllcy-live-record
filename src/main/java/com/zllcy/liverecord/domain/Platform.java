package com.zllcy.liverecord.domain;

import java.util.List;
import java.util.Locale;

public enum Platform {
    BILIBILI("B站", "https://live.bilibili.com/", "10000", List.of(
            new QualityOption("10000", "原画"),
            new QualityOption("400", "蓝光"),
            new QualityOption("250", "超清"),
            new QualityOption("150", "高清"),
            new QualityOption("80", "流畅"))),

    DOUYIN("抖音", "https://live.douyin.com/", "origin", List.of(
            new QualityOption("origin", "原画"),
            new QualityOption("hd", "高清"),
            new QualityOption("sd", "标清"))),

    DOUYU("斗鱼", "https://www.douyu.com/", "0", List.of(
            new QualityOption("0", "原画"),
            new QualityOption("8", "蓝光8M"),
            new QualityOption("4", "蓝光4M"),
            new QualityOption("3", "超清"),
            new QualityOption("2", "高清"))),

    HUYA("虎牙", "https://www.huya.com/", "0", List.of(
            new QualityOption("0", "原画"),
            new QualityOption("-1", "真原画"),
            new QualityOption("14100", "2K HDR"),
            new QualityOption("14000", "2K"),
            new QualityOption("4200", "HDR"),
            new QualityOption("4000", "蓝光4M"),
            new QualityOption("2000", "超清"),
            new QualityOption("500", "流畅")));

    private final String label;
    private final String homeUrl;
    private final String defaultQuality;
    private final List<QualityOption> qualityOptions;

    Platform(String label, String homeUrl, String defaultQuality, List<QualityOption> qualityOptions) {
        this.label = label;
        this.homeUrl = homeUrl;
        this.defaultQuality = defaultQuality;
        this.qualityOptions = qualityOptions;
    }

    public String getLabel() {
        return label;
    }

    public String getHomeUrl() {
        return homeUrl;
    }

    public String getDefaultQuality() {
        return defaultQuality;
    }

    public List<QualityOption> getQualityOptions() {
        return qualityOptions;
    }

    public boolean supportsQuality(String value) {
        return value != null && qualityOptions.stream().anyMatch(option -> option.value().equals(value));
    }

    public String qualityLabel(String value) {
        if (value == null) {
            return "";
        }
        return qualityOptions.stream()
                .filter(option -> option.value().equals(value))
                .map(QualityOption::label)
                .findFirst()
                .orElse(value);
    }

    public static Platform from(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("平台不能为空");
        }
        return switch (value.trim().toLowerCase(Locale.ROOT)) {
            case "bilibili", "bili", "b站" -> BILIBILI;
            case "douyin", "dy", "抖音" -> DOUYIN;
            case "douyu", "斗鱼" -> DOUYU;
            case "huya", "虎牙" -> HUYA;
            default -> throw new IllegalArgumentException("不支持的平台: " + value);
        };
    }
}
