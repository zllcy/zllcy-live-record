package com.zllcy.liverecord.service;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class Mp4ConversionFilesTest {

    private static final Path DIR = Path.of("records", "bilibili", "主播");

    @Test
    void flvAndMp4ShareTheSameMarkerAndRoundTripToMp4() {
        Path flv = DIR.resolve("主播-20261209-090000.flv");
        Path mp4 = DIR.resolve("主播-20261209-090000.mp4");

        Path marker = Mp4ConversionFiles.markerFor(flv);

        assertEquals(DIR.resolve("主播-20261209-090000.mp4.pending"), marker);
        assertEquals(marker, Mp4ConversionFiles.markerFor(mp4));
        assertEquals(mp4, Mp4ConversionFiles.targetForMarker(marker));
        assertEquals("主播-20261209-090000", Mp4ConversionFiles.baseName(mp4));
        assertEquals(DIR.resolve("主播-20261209-090000.mp4.part"),
                Mp4ConversionFiles.tempFor(mp4));
    }

    @Test
    void suffixNumberingIsPreserved() {
        Path flv = DIR.resolve("主播_2.ts");
        Path marker = Mp4ConversionFiles.markerFor(flv);

        assertEquals(DIR.resolve("主播_2.mp4.pending"), marker);
        assertEquals(DIR.resolve("主播_2.mp4"), Mp4ConversionFiles.targetForMarker(marker));
    }

    @Test
    void rejectsPathsThatAreNotMarkers() {
        assertThrows(IllegalArgumentException.class,
                () -> Mp4ConversionFiles.targetForMarker(DIR.resolve("主播.mp4")));
    }
}
