package com.zllcy.liverecord.repository;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zllcy.liverecord.config.AppProperties;
import com.zllcy.liverecord.domain.AppSettings;
import com.zllcy.liverecord.domain.Platform;
import com.zllcy.liverecord.domain.RecordFile;
import com.zllcy.liverecord.domain.RecordTask;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * 使用单个 JSON 文件保存任务与录制记录。数据量很小，启动时全部载入内存，
 * 每次修改后原子写回文件，避免引入数据库。
 */
@Component
public class JsonStore {

    private static final Logger log = LoggerFactory.getLogger(JsonStore.class);

    private final ObjectMapper objectMapper;
    private final Path dataFile;
    private final Path tempFile;
    private final Data data;

    public JsonStore(ObjectMapper objectMapper, AppProperties props) {
        this.objectMapper = objectMapper;
        this.dataFile = Path.of(props.getDataFile()).toAbsolutePath().normalize();
        this.tempFile = dataFile.resolveSibling(dataFile.getFileName().toString() + ".tmp");
        this.data = load();
        log.info("数据文件: {}（任务 {} 个，录制记录 {} 条）",
                dataFile, data.getTasks().size(), data.getFiles().size());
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
                persist();
                return task;
            }
        }
        tasks.add(task);
        persist();
        return task;
    }

    public synchronized void deleteTask(long id) {
        if (data.getTasks().removeIf(task -> task.getId() != null && task.getId() == id)) {
            persist();
        }
    }

    public synchronized List<RecordFile> files() {
        return new ArrayList<>(data.getFiles());
    }

    public synchronized Optional<RecordFile> findFile(long id) {
        return data.getFiles().stream()
                .filter(file -> file.getId() != null && file.getId() == id)
                .findFirst();
    }

    public synchronized RecordFile saveFile(RecordFile file) {
        if (file.getId() == null) {
            file.setId(data.nextFileId());
        }
        List<RecordFile> files = data.getFiles();
        for (int i = 0; i < files.size(); i++) {
            if (Objects.equals(files.get(i).getId(), file.getId())) {
                files.set(i, file);
                persist();
                return file;
            }
        }
        files.add(file);
        persist();
        return file;
    }

    public synchronized void deleteFile(long id) {
        if (data.getFiles().removeIf(file -> file.getId() != null && file.getId() == id)) {
            persist();
        }
    }

    public synchronized AppSettings settings() {
        return data.getSettings().copy();
    }

    public synchronized AppSettings saveSettings(AppSettings settings) {
        data.setSettings(settings == null ? new AppSettings() : settings.copy());
        persist();
        return data.getSettings().copy();
    }

    private Data load() {
        if (!Files.exists(dataFile)) {
            return new Data();
        }
        try {
            Data loaded = objectMapper.readValue(dataFile.toFile(), Data.class);
            if (loaded == null) {
                return new Data();
            }
            if (loaded.getTasks() == null) {
                loaded.setTasks(new ArrayList<>());
            }
            if (loaded.getFiles() == null) {
                loaded.setFiles(new ArrayList<>());
            }
            if (loaded.getSettings() == null) {
                loaded.setSettings(new AppSettings());
            }
            long maxTaskId = loaded.getTasks().stream()
                    .map(RecordTask::getId)
                    .filter(Objects::nonNull)
                    .mapToLong(Long::longValue)
                    .max()
                    .orElse(0L);
            long maxFileId = loaded.getFiles().stream()
                    .map(RecordFile::getId)
                    .filter(Objects::nonNull)
                    .mapToLong(Long::longValue)
                    .max()
                    .orElse(0L);
            loaded.setTaskSequence(Math.max(loaded.getTaskSequence(), maxTaskId));
            loaded.setFileSequence(Math.max(loaded.getFileSequence(), maxFileId));
            return loaded;
        } catch (IOException e) {
            throw new IllegalStateException("读取数据文件失败，请检查或备份后删除 " + dataFile + ": "
                    + e.getMessage(), e);
        }
    }

    private void persist() {
        Path parent = dataFile.getParent();
        try {
            if (parent != null) {
                Files.createDirectories(parent);
            }
            objectMapper.writerWithDefaultPrettyPrinter().writeValue(tempFile.toFile(), data);
            try {
                Files.move(tempFile, dataFile,
                        StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tempFile, dataFile, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            throw new IllegalStateException("保存数据文件失败: " + e.getMessage(), e);
        }
    }

    public static class Data {

        private long taskSequence;
        private long fileSequence;
        private AppSettings settings = new AppSettings();
        private List<RecordTask> tasks = new ArrayList<>();
        private List<RecordFile> files = new ArrayList<>();

        long nextTaskId() {
            return ++taskSequence;
        }

        long nextFileId() {
            return ++fileSequence;
        }

        public long getTaskSequence() {
            return taskSequence;
        }

        public void setTaskSequence(long taskSequence) {
            this.taskSequence = taskSequence;
        }

        public long getFileSequence() {
            return fileSequence;
        }

        public void setFileSequence(long fileSequence) {
            this.fileSequence = fileSequence;
        }

        public AppSettings getSettings() {
            return settings;
        }

        public void setSettings(AppSettings settings) {
            this.settings = settings;
        }

        public List<RecordTask> getTasks() {
            return tasks;
        }

        public void setTasks(List<RecordTask> tasks) {
            this.tasks = tasks;
        }

        public List<RecordFile> getFiles() {
            return files;
        }

        public void setFiles(List<RecordFile> files) {
            this.files = files;
        }
    }
}
