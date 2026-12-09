package com.zllcy.liverecord.repository;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zllcy.liverecord.config.AppProperties;
import com.zllcy.liverecord.domain.AppSettings;
import com.zllcy.liverecord.domain.OutputFormat;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SettingsStoreTest {

    @TempDir
    Path tempDir;

    private ObjectMapper mapper;
    private AppProperties props;

    @BeforeEach
    void setUp() {
        mapper = new ObjectMapper().findAndRegisterModules();
        props = new AppProperties();
        props.setDataDir(tempDir.resolve("data").toString());
    }

    @Test
    void defaultsWhenFileMissing() {
        SettingsStore store = new SettingsStore(mapper, props);

        AppSettings settings = store.get();
        assertEquals(OutputFormat.AUTO, settings.getOutputFormat());
        assertEquals("", settings.getFileNameTemplate());
        assertFalse(Files.exists(tempDir.resolve("data").resolve(SettingsStore.FILE_NAME)));
    }

    @Test
    void persistsSettingsAcrossReloads() throws Exception {
        SettingsStore store = new SettingsStore(mapper, props);
        AppSettings settings = store.get();
        settings.setOutputFormat(OutputFormat.MP4);
        settings.setFileNameTemplate("{平台}-{主播名称}-{日期}-{时间}");
        settings.setBilibiliCookie("SESSDATA=token");
        store.save(settings);

        Path settingsFile = tempDir.resolve("data").resolve(SettingsStore.FILE_NAME);
        assertTrue(Files.exists(settingsFile));
        String content = Files.readString(settingsFile);
        assertTrue(content.contains("\"outputFormat\""));
        assertFalse(content.contains("\"settings\""));
        assertFalse(content.contains("\"tasks\""));

        SettingsStore reloaded = new SettingsStore(mapper, props);
        assertEquals(OutputFormat.MP4, reloaded.get().getOutputFormat());
        assertEquals("{平台}-{主播名称}-{日期}-{时间}", reloaded.get().getFileNameTemplate());
        assertEquals("SESSDATA=token", reloaded.get().getBilibiliCookie());
    }
}
