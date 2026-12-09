package com.zllcy.liverecord.repository;

import com.zllcy.liverecord.domain.Platform;
import com.zllcy.liverecord.domain.RecordTask;
import org.springframework.stereotype.Repository;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;

@Repository
public class RecordTaskRepository {

    private static final Comparator<RecordTask> NEWEST_FIRST =
            Comparator.comparing(RecordTask::getCreatedAt, Comparator.nullsLast(Comparator.reverseOrder()));

    private final TaskStore store;

    public RecordTaskRepository(TaskStore store) {
        this.store = store;
    }

    public List<RecordTask> findByEnabledTrue() {
        return store.tasks().stream().filter(RecordTask::isEnabled).toList();
    }

    public Optional<RecordTask> findByPlatformAndRoomId(Platform platform, String roomId) {
        return store.findTask(platform, roomId);
    }

    public List<RecordTask> findAllByOrderByCreatedAtDesc() {
        return store.tasks().stream().sorted(NEWEST_FIRST).toList();
    }

    public Optional<RecordTask> findById(long id) {
        return store.findTask(id);
    }

    public RecordTask save(RecordTask task) {
        return store.saveTask(task);
    }

    public void delete(RecordTask task) {
        if (task.getId() != null) {
            store.deleteTask(task.getId());
        }
    }

    public long count() {
        return store.countTasks();
    }
}
