package com.zllcy.liverecord.domain;

public enum RecordStatus {
    RECORDING("录制中"),
    PROCESSING("转换中"),
    COMPLETED("已完成"),
    STOPPED("已停止"),
    FAILED("失败"),
    INTERRUPTED("已中断");

    private final String label;

    RecordStatus(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
