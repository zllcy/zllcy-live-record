package com.zllcy.liverecord.web.api.dto;

/**
 * 可播放的预览视频地址。FLV / TS 会先转封装为 MP4 并缓存。
 */
public record PreviewView(String fileName, String url) {
}
