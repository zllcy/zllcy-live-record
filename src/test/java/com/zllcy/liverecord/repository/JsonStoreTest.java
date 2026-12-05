package com.zllcy.liverecord.repository;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zllcy.liverecord.config.AppProperties;
import com.zllcy.liverecord.domain.AppSettings;
import com.zllcy.liverecord.domain.OutputFormat;
import com.zllcy.liverecord.domain.Platform;
import com.zllcy.liverecord.domain.RecordFile;
import com.zllcy.liverecord.domain.RecordStatus;
import com.zllcy.liverecord.domain.RecordTask;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JsonStoreTest {

    @TempDir
    Path tempDir;

    private ObjectMapper mapper;
    private AppProperties props;

    @BeforeEach
    void setUp() {
        mapper = new ObjectMapper().findAndRegisterModules();
        props = new AppProperties();
        props.setDataFile(tempDir.resolve("data/store.json").toString());
    }

    @Test
    void persistsTasksAndFilesAcrossReloads() throws Exception {
        JsonStore store = new JsonStore(mapper, props);

        RecordTask task = new RecordTask();
        task.setPlatform(Platform.BILIBILI);
        task.setRoomId("6");
        task.setQuality("10000");
        task.setName("测试直播间");
        task.setAutoRecord(true);
        task.setEnabled(true);
        store.saveTask(task);

        RecordFile file = new RecordFile();
        file.setTaskId(task.getId());
        file.setPlatform(Platform.BILIBILI);
        file.setRoomId("6");
        file.setStreamerName("主播");
        file.setRoomTitle("标题");
        file.setFileName("20261204-170000_6.flv");
        file.setRelativePath("bilibili/主播/20261204-170000_6.flv");
        file.setStartedAt(Instant.parse("2026-12-04T09:00:00Z"));
        file.setStatus(RecordStatus.RECORDING);
        store.saveFile(file);

        assertEquals(1L, task.getId());
        assertEquals(1L, file.getId());
        assertNotNull(task.getCreatedAt());
        assertTrue(Files.exists(Path.of(props.getDataFile())));

        JsonStore reloaded = new JsonStore(mapper, props);
        RecordTask loadedTask = reloaded.findTask(1).orElseThrow();
        assertEquals("测试直播间", loadedTask.getName());
        assertEquals(Platform.BILIBILI, loadedTask.getPlatform());
        assertEquals(Instant.parse("2026-12-04T09:00:00Z"),
                reloaded.findFile(1).orElseThrow().getStartedAt());
        assertEquals(RecordStatus.RECORDING, reloaded.findFile(1).orElseThrow().getStatus());
        assertEquals(OutputFormat.AUTO, reloaded.settings().getOutputFormat());

        AppSettings changed = reloaded.settings();
        changed.setOutputFormat(OutputFormat.MP4);
        changed.setFileNameTemplate("{平台}-{主播名称}-{日期}-{时间}");
        changed.setBilibiliCookie("SESSDATA=token");
        reloaded.saveSettings(changed);
        JsonStore settingsReloaded = new JsonStore(mapper, props);
        assertEquals(OutputFormat.MP4, settingsReloaded.settings().getOutputFormat());
        assertEquals("{平台}-{主播名称}-{日期}-{时间}", settingsReloaded.settings().getFileNameTemplate());
        assertEquals("SESSDATA=token", settingsReloaded.settings().getBilibiliCookie());

        RecordTask second = new RecordTask();
        second.setPlatform(Platform.DOUYIN);
        second.setRoomId("123");
        second.setQuality("origin");
        reloaded.saveTask(second);
        assertEquals(2L, second.getId(), "序列号应在重启后继续递增");
    }

    @Test
    void deletesArePersisted() {
        JsonStore store = new JsonStore(mapper, props);
        RecordTask task = new RecordTask();
        task.setPlatform(Platform.DOUYIN);
        task.setRoomId("456");
        task.setQuality("origin");
        store.saveTask(task);

        RecordFile file = new RecordFile();
        file.setTaskId(task.getId());
        file.setPlatform(Platform.DOUYIN);
        file.setRoomId("456");
        file.setFileName("a.ts");
        file.setRelativePath("douyin/a.ts");
        file.setStartedAt(Instant.now());
        file.setStatus(RecordStatus.COMPLETED);
        store.saveFile(file);

        store.deleteFile(file.getId());
        store.deleteTask(task.getId());

        JsonStore reloaded = new JsonStore(mapper, props);
        assertTrue(reloaded.tasks().isEmpty());
        assertTrue(reloaded.files().isEmpty());
        assertFalse(reloaded.findTask(task.getId()).isPresent());
    }
}
