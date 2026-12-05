package com.zllcy.liverecord.domain;

public enum LiveStatus {
    UNKNOWN("待检测"),
    LIVE("直播中"),
    OFFLINE("未开播"),
    ROUND("轮播中"),
    ERROR("检测异常");

    private final String label;

    LiveStatus(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }

    public boolean isLive() {
        return this == LIVE;
    }
}
