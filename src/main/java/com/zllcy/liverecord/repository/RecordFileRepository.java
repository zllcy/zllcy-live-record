package com.zllcy.liverecord.repository;

import com.zllcy.liverecord.domain.RecordFile;
import com.zllcy.liverecord.domain.RecordStatus;
import org.springframework.stereotype.Repository;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

@Repository
public class RecordFileRepository {

    private static final Comparator<RecordFile> NEWEST_FIRST =
            Comparator.comparing(RecordFile::getStartedAt, Comparator.nullsLast(Comparator.reverseOrder()));

    private final JsonStore store;

    public RecordFileRepository(JsonStore store) {
        this.store = store;
    }

    public List<RecordFile> findTop500ByOrderByStartedAtDesc() {
        return store.files().stream()
                .sorted(NEWEST_FIRST)
                .limit(500)
                .toList();
    }

    public List<RecordFile> findTop500ByTaskIdOrderByStartedAtDesc(Long taskId) {
        return store.files().stream()
                .filter(file -> Objects.equals(file.getTaskId(), taskId))
                .sorted(NEWEST_FIRST)
                .limit(500)
                .toList();
    }

    public List<RecordFile> findByStatus(RecordStatus status) {
        return store.files().stream()
                .filter(file -> file.getStatus() == status)
                .toList();
    }

    public Optional<RecordFile> findById(long id) {
        return store.findFile(id);
    }

    public RecordFile save(RecordFile file) {
        return store.saveFile(file);
    }

    public void delete(RecordFile file) {
        if (file.getId() != null) {
            store.deleteFile(file.getId());
        }
    }
}
