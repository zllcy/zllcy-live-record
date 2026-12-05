package com.zllcy.liverecord.service;

public enum StopReason {
    /** 用户手动停止。 */
    MANUAL,
    /** 检测到直播结束。 */
    OFFLINE,
    /** 任务被禁用。 */
    DISABLED,
    /** 任务被删除。 */
    DELETED,
    /** 应用关闭。 */
    SHUTDOWN
}
