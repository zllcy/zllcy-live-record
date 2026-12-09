package com.zllcy.liverecord.domain;

/**
 * 录制文件状态。文件不持久化状态，完全根据内存中的录制进程和磁盘上的转换标记推断。
 */
public enum RecordStatus {
    RECORDING("录制中"),
    PROCESSING("转换中"),
    COMPLETED("已完成");

    private final String label;

    RecordStatus(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
