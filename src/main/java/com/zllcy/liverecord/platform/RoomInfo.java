package com.zllcy.liverecord.platform;

import com.zllcy.liverecord.domain.LiveStatus;
import com.zllcy.liverecord.domain.Platform;

/**
 * 直播间当前状态快照。roomId 为平台真实房间号（B站可能和用户填写的短号不同）。
 */
public record RoomInfo(
        Platform platform,
        String roomId,
        LiveStatus status,
        String title,
        String streamerName,
        String coverUrl) {

    public boolean isLive() {
        return status.isLive();
    }
}
