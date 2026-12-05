package com.zllcy.liverecord.service;

import com.zllcy.liverecord.config.AppProperties;
import com.zllcy.liverecord.domain.AppSettings;
import com.zllcy.liverecord.domain.OutputFormat;
import com.zllcy.liverecord.repository.JsonStore;
import com.zllcy.liverecord.web.api.dto.SettingsUpdateRequest;
import com.zllcy.liverecord.web.api.dto.SettingsView;
import org.springframework.stereotype.Service;

@Service
public class SettingsService {

    private final JsonStore store;
    private final AppProperties props;

    public SettingsService(JsonStore store, AppProperties props) {
        this.store = store;
        this.props = props;
    }

    public SettingsView view() {
        return toView(store.settings());
    }

    public SettingsView update(SettingsUpdateRequest request) {
        AppSettings settings = store.settings();
        if (request.outputFormat() != null) {
            settings.setOutputFormat(OutputFormat.from(request.outputFormat()));
        }
        if (request.fileNameTemplate() != null) {
            String template = request.fileNameTemplate().trim();
            if (template.isEmpty()) {
                settings.setFileNameTemplate("");
            } else {
                RecordingFileNames.validateTemplate(template);
                settings.setFileNameTemplate(template);
            }
        }
        if (request.bilibiliCookie() != null) {
            settings.setBilibiliCookie(normalizeCookie(request.bilibiliCookie()));
        }
        if (request.douyinCookie() != null) {
            settings.setDouyinCookie(normalizeCookie(request.douyinCookie()));
        }
        return toView(store.saveSettings(settings));
    }

    public OutputFormat outputFormat() {
        return store.settings().getOutputFormat();
    }

    public String fileNameTemplate() {
        return RecordingFileNames.effectiveTemplate(store.settings().getFileNameTemplate());
    }

    /**
     * 页面配置优先，留空时回退到环境变量。
     */
    public String bilibiliCookie() {
        String configured = store.settings().getBilibiliCookie();
        return configured == null || configured.isBlank()
                ? props.getBilibili().getCookie()
                : configured.trim();
    }

    public String douyinCookie() {
        String configured = store.settings().getDouyinCookie();
        return configured == null || configured.isBlank()
                ? props.getDouyin().getCookie()
                : configured.trim();
    }

    private SettingsView toView(AppSettings settings) {
        return new SettingsView(
                settings.getOutputFormat().name(),
                settings.getOutputFormat().getLabel(),
                RecordingFileNames.effectiveTemplate(settings.getFileNameTemplate()),
                settings.getBilibiliCookie(),
                settings.getDouyinCookie(),
                notBlank(props.getBilibili().getCookie()),
                notBlank(props.getDouyin().getCookie()));
    }

    private static String normalizeCookie(String value) {
        return value.replace("\r", "").replace("\n", "").trim();
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }
}
