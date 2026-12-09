package com.zllcy.liverecord.repository;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * 单个 JSON 文件的读写工具。每个存储实现只负责一个文件，
 * 写入时先写同目录的临时文件，再用原子移动替换正式文件。
 */
abstract class JsonFileStore {

    protected final ObjectMapper objectMapper;
    protected final Path file;

    protected JsonFileStore(ObjectMapper objectMapper, Path file) {
        this.objectMapper = objectMapper;
        this.file = file;
    }

    protected <T> T read(Path path, Class<T> type) throws IOException {
        return objectMapper.readValue(path.toFile(), type);
    }

    protected void write(Object value) {
        writeFile(objectMapper, file, value);
    }

    static void writeFile(ObjectMapper objectMapper, Path file, Object value) {
        Path parent = file.getParent();
        Path tempFile = file.resolveSibling(file.getFileName().toString() + ".tmp");
        try {
            if (parent != null) {
                Files.createDirectories(parent);
            }
            objectMapper.writerWithDefaultPrettyPrinter().writeValue(tempFile.toFile(), value);
            try {
                Files.move(tempFile, file,
                        StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tempFile, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            throw new IllegalStateException("保存数据文件失败: " + file + ": " + e.getMessage(), e);
        }
    }
}
