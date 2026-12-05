package com.zllcy.liverecord.service;

import com.zllcy.liverecord.domain.Platform;
import org.junit.jupiter.api.Test;

import java.time.ZoneId;
import java.time.ZonedDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RecordingFileNamesTest {

    private static final ZonedDateTime STARTED_AT =
            ZonedDateTime.of(2026, 12, 4, 17, 45, 11, 0, ZoneId.of("Asia/Shanghai"));

    @Test
    void defaultTemplateUsesStreamerDateAndStartTime() {
        assertEquals("英雄联盟赛事-20261204-174511",
                RecordingFileNames.resolve(null, "英雄联盟赛事", "6", Platform.BILIBILI, STARTED_AT));
        assertEquals("英雄联盟赛事-20261204-174511",
                RecordingFileNames.resolve("   ", "英雄联盟赛事", "6", Platform.BILIBILI, STARTED_AT));
    }

    @Test
    void customTemplateSupportsOrderingAndStaticText() {
        assertEquals("B站_6_主播A_B_20261204_174511",
                RecordingFileNames.resolve("{平台}_{房间号}_{主播名称}_{日期}_{时间}",
                        "主播A/B", "6", Platform.BILIBILI, STARTED_AT));
    }

    @Test
    void englishAliasesAreSupported() {
        assertEquals("live-someone-20261204-174511",
                RecordingFileNames.resolve("live-{streamer}-{date}-{time}",
                        "someone", "6", Platform.DOUYIN, STARTED_AT));
    }

    @Test
    void unknownTokenIsRejected() {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> RecordingFileNames.validateTemplate("{主播名称}-{unknown}"));
        assertTrue(error.getMessage().contains("不支持的占位符"));
    }

    @Test
    void longNamesAreTruncatedAndInvalidCharactersReplaced() {
        String longName = "主".repeat(200) + ":*?";
        String result = RecordingFileNames.resolve("{主播名称}", longName, "6", Platform.BILIBILI, STARTED_AT);
        assertEquals(120, result.codePointCount(0, result.length()));
        assertEquals("recording", RecordingFileNames.resolve("...", "主播", "6", Platform.BILIBILI, STARTED_AT));
    }
}
