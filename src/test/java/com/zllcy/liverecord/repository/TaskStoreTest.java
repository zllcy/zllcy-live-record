package com.zllcy.liverecord.repository;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zllcy.liverecord.config.AppProperties;
import com.zllcy.liverecord.domain.Platform;
import com.zllcy.liverecord.domain.RecordTask;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TaskStoreTest {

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
    void persistsTasksAcrossReloads() throws Exception {
        TaskStore store = new TaskStore(mapper, props);
        RecordTask task = new RecordTask();
        task.setPlatform(Platform.BILIBILI);
        task.setRoomId("6");
        task.setQuality("10000");
        task.setName("测试直播间");
        task.setAutoRecord(true);
        task.setEnabled(true);
        store.saveTask(task);

        assertEquals(1L, task.getId());
        Path tasksFile = tempDir.resolve("data").resolve(TaskStore.FILE_NAME);
        assertTrue(Files.exists(tasksFile));

        TaskStore reloaded = new TaskStore(mapper, props);
        RecordTask loaded = reloaded.findTask(1).orElseThrow();
        assertEquals("测试直播间", loaded.getName());
        assertEquals(Platform.BILIBILI, loaded.getPlatform());
        assertFalse(reloaded.findTask(2).isPresent());

        RecordTask second = new RecordTask();
        second.setPlatform(Platform.DOUYIN);
        second.setRoomId("123");
        reloaded.saveTask(second);
        assertEquals(2L, second.getId(), "序列号应在重启后继续递增");

        String content = Files.readString(tasksFile);
        assertFalse(content.contains("\"settings\""));
        assertFalse(content.contains("\"files\""));
    }

    @Test
    void deletesArePersisted() {
        TaskStore store = new TaskStore(mapper, props);
        RecordTask task = new RecordTask();
        task.setPlatform(Platform.DOUYIN);
        task.setRoomId("456");
        store.saveTask(task);

        store.deleteTask(task.getId());

        TaskStore reloaded = new TaskStore(mapper, props);
        assertTrue(reloaded.tasks().isEmpty());
        assertFalse(reloaded.findTask(task.getId()).isPresent());
    }
}
