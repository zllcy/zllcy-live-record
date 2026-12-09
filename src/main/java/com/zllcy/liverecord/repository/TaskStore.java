package com.zllcy.liverecord.repository;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zllcy.liverecord.config.AppProperties;
import com.zllcy.liverecord.domain.Platform;
import com.zllcy.liverecord.domain.RecordTask;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * 直播间任务的持久化，只负责数据目录下的 {@code tasks.json}。
 */
@Component
public class TaskStore extends JsonFileStore {

    static final String FILE_NAME = "tasks.json";

    private static final Logger log = LoggerFactory.getLogger(TaskStore.class);

    private final Data data;

    public TaskStore(ObjectMapper objectMapper, AppProperties props) {
        super(objectMapper, props.dataDirPath().resolve(FILE_NAME));
        this.data = load();
        log.info("直播间任务文件: {}（{} 个任务）", file, data.getTasks().size());
    }

    public synchronized List<RecordTask> tasks() {
        return new ArrayList<>(data.getTasks());
    }

    public synchronized Optional<RecordTask> findTask(long id) {
        return data.getTasks().stream()
                .filter(task -> task.getId() != null && task.getId() == id)
                .findFirst();
    }

    public synchronized Optional<RecordTask> findTask(Platform platform, String roomId) {
        return data.getTasks().stream()
                .filter(task -> task.getPlatform() == platform && Objects.equals(task.getRoomId(), roomId))
                .findFirst();
    }

    public synchronized long countTasks() {
        return data.getTasks().size();
    }

    public synchronized RecordTask saveTask(RecordTask task) {
        Instant now = Instant.now();
        if (task.getId() == null) {
            task.setId(data.nextTaskId());
        }
        if (task.getCreatedAt() == null) {
            task.setCreatedAt(now);
        }
        task.setUpdatedAt(now);

        List<RecordTask> tasks = data.getTasks();
        for (int i = 0; i < tasks.size(); i++) {
            if (Objects.equals(tasks.get(i).getId(), task.getId())) {
                tasks.set(i, task);
                write(data);
                return task;
            }
        }
        tasks.add(task);
        write(data);
        return task;
    }

    public synchronized void deleteTask(long id) {
        if (data.getTasks().removeIf(task -> task.getId() != null && task.getId() == id)) {
            write(data);
        }
    }

    private Data load() {
        if (!Files.exists(file)) {
            return new Data();
        }
        try {
            Data loaded = read(file, Data.class);
            if (loaded == null) {
                return new Data();
            }
            normalize(loaded);
            return loaded;
        } catch (IOException e) {
            throw new IllegalStateException("读取任务文件失败，请检查或备份后删除 " + file + ": "
                    + e.getMessage(), e);
        }
    }

    private static void normalize(Data loaded) {
        if (loaded.getTasks() == null) {
            loaded.setTasks(new ArrayList<>());
        }
        long maxTaskId = loaded.getTasks().stream()
                .map(RecordTask::getId)
                .filter(Objects::nonNull)
                .mapToLong(Long::longValue)
                .max()
                .orElse(0L);
        loaded.setTaskSequence(Math.max(loaded.getTaskSequence(), maxTaskId));
    }

    public static class Data {

        private long taskSequence;
        private List<RecordTask> tasks = new ArrayList<>();

        long nextTaskId() {
            return ++taskSequence;
        }

        public long getTaskSequence() {
            return taskSequence;
        }

        public void setTaskSequence(long taskSequence) {
            this.taskSequence = taskSequence;
        }

        public List<RecordTask> getTasks() {
            return tasks;
        }

        public void setTasks(List<RecordTask> tasks) {
            this.tasks = tasks;
        }
    }
}
