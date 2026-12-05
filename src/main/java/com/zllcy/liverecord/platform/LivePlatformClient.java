package com.zllcy.liverecord.platform;

import com.zllcy.liverecord.domain.Platform;

public interface LivePlatformClient {

    Platform platform();

    /**
     * 查询直播间状态。
     *
     * @param roomId 用户录入的房间号（B站短号也可以）
     */
    RoomInfo fetchRoomInfo(String roomId);

    /**
     * 获取可录制的直播流。
     *
     * @param roomId  平台真实房间号（使用 RoomInfo.roomId）
     * @param quality 任务配置的清晰度
     */
    StreamInfo fetchStream(String roomId, String quality);
}
