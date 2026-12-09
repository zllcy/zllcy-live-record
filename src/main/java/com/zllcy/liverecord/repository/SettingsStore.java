package com.zllcy.liverecord.repository;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zllcy.liverecord.config.AppProperties;
import com.zllcy.liverecord.domain.AppSettings;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 页面设置的持久化，只负责数据目录下的 {@code settings.json}，
 * 文件内容就是设置对象本身，不包含任务等其他数据。
 */
@Component
public class SettingsStore extends JsonFileStore {

    static final String FILE_NAME = "settings.json";

    private static final Logger log = LoggerFactory.getLogger(SettingsStore.class);

    private AppSettings settings;

    public SettingsStore(ObjectMapper objectMapper, AppProperties props) {
        super(objectMapper, props.dataDirPath().resolve(FILE_NAME));
        this.settings = load();
        log.info("页面设置文件: {}", file);
    }

    public synchronized AppSettings get() {
        return settings.copy();
    }

    public synchronized AppSettings save(AppSettings value) {
        settings = value == null ? new AppSettings() : value.copy();
        write(settings);
        return settings.copy();
    }

    private AppSettings load() {
        if (!Files.exists(file)) {
            return new AppSettings();
        }
        try {
            AppSettings loaded = read(file, AppSettings.class);
            return loaded == null ? new AppSettings() : loaded;
        } catch (IOException e) {
            throw new IllegalStateException("读取设置文件失败，请检查或备份后删除 " + file + ": "
                    + e.getMessage(), e);
        }
    }
}
