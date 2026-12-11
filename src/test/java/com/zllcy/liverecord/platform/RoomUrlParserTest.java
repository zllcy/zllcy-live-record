package com.zllcy.liverecord.platform;

import com.zllcy.liverecord.domain.Platform;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RoomUrlParserTest {

    private HttpSupport http;
    private RoomUrlParser parser;

    @BeforeEach
    void setUp() {
        http = mock(HttpSupport.class);
        parser = new RoomUrlParser(http);
    }

    @Test
    void parsesPlainRoomId() {
        assertEquals("6", parser.parse(Platform.BILIBILI, "6"));
        assertEquals("369324308707", parser.parse(Platform.DOUYIN, " 369324308707 "));
        assertEquals("9999", parser.parse(Platform.DOUYU, " 9999 "));
        assertEquals("660000", parser.parse(Platform.HUYA, "660000"));
        assertEquals("lpl", parser.parse(Platform.HUYA, "lpl"));
    }

    @Test
    void parsesBilibiliLinks() {
        assertEquals("6", parser.parse(Platform.BILIBILI, "https://live.bilibili.com/6?spm_id_from=333"));
        assertEquals("7734200", parser.parse(Platform.BILIBILI, "https://live.bilibili.com/blanc/7734200"));
        assertEquals("456", parser.parse(Platform.BILIBILI,
                "https://live.bilibili.com/h5/123?room_id=456&broadcast_type=0"));
        assertEquals("666", parser.parse(Platform.BILIBILI, "live.bilibili.com/666"));
    }

    @Test
    void parsesDouyinLinks() {
        assertEquals("369324308707", parser.parse(Platform.DOUYIN, "https://live.douyin.com/369324308707"));
        assertEquals("888", parser.parse(Platform.DOUYIN,
                "https://www.douyin.com/follow?web_rid=888&from=web_code_link"));
        assertEquals("999", parser.parse(Platform.DOUYIN, "live.douyin.com/999"));
    }

    @Test
    void parsesDouyuLinks() {
        assertEquals("9999", parser.parse(Platform.DOUYU, "https://www.douyu.com/9999"));
        assertEquals("9999", parser.parse(Platform.DOUYU, "https://www.douyu.com/9999?dyshid=abc"));
        assertEquals("888", parser.parse(Platform.DOUYU,
                "https://www.douyu.com/topic/xxx?rid=888"));
        assertEquals("666", parser.parse(Platform.DOUYU, "douyu.com/666"));
    }

    @Test
    void parsesHuyaLinks() {
        assertEquals("660000", parser.parse(Platform.HUYA, "https://www.huya.com/660000"));
        assertEquals("660000", parser.parse(Platform.HUYA,
                "https://www.huya.com/660000?shareid=123456"));
        assertEquals("lpl", parser.parse(Platform.HUYA, "https://www.huya.com/lpl"));
        assertEquals("777", parser.parse(Platform.HUYA,
                "https://www.huya.com/g?roomid=777"));
        assertEquals("888", parser.parse(Platform.HUYA, "m.huya.com/888"));
    }

    @Test
    void extractsUrlFromShareText() {
        assertEquals("7734200", parser.parse(Platform.BILIBILI,
                "【直播】快来围观 https://live.bilibili.com/7734200 点击进入"));
        assertEquals("369324308707", parser.parse(Platform.DOUYIN,
                "7- #在抖音，记录美好生活# https://live.douyin.com/369324308707 复制打开抖音"));
    }

    @Test
    void followsShortLinks() {
        when(http.resolveRedirect(anyString(), anyMap()))
                .thenReturn(URI.create("https://live.bilibili.com/42"));

        assertEquals("42", parser.parse(Platform.BILIBILI, "https://b23.tv/abcdefg"));
    }

    @Test
    void rejectsMismatchedOrUnrecognizedInput() {
        assertThrows(IllegalArgumentException.class,
                () -> parser.parse(Platform.DOUYIN, "https://live.bilibili.com/6"));
        assertThrows(IllegalArgumentException.class,
                () -> parser.parse(Platform.BILIBILI, "https://example.com/live/123"));
        assertThrows(IllegalArgumentException.class,
                () -> parser.parse(Platform.DOUYU, "https://www.huya.com/660000"));
        assertThrows(IllegalArgumentException.class,
                () -> parser.parse(Platform.HUYA, "https://www.douyu.com/9999"));
        assertThrows(IllegalArgumentException.class,
                () -> parser.parse(Platform.BILIBILI, "not a room"));
        assertThrows(IllegalArgumentException.class,
                () -> parser.parse(Platform.BILIBILI, " "));
    }
}
