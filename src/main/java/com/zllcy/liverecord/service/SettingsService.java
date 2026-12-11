package com.zllcy.liverecord.service;

import com.zllcy.liverecord.config.AppProperties;
import com.zllcy.liverecord.domain.AppSettings;
import com.zllcy.liverecord.domain.OutputFormat;
import com.zllcy.liverecord.repository.SettingsStore;
import com.zllcy.liverecord.web.api.dto.SettingsUpdateRequest;
import com.zllcy.liverecord.web.api.dto.SettingsView;
import org.springframework.stereotype.Service;

@Service
public class SettingsService {

    private final SettingsStore store;
    private final AppProperties props;

    public SettingsService(SettingsStore store, AppProperties props) {
        this.store = store;
        this.props = props;
    }

    public SettingsView view() {
        return toView(store.get());
    }

    public SettingsView update(SettingsUpdateRequest request) {
        AppSettings settings = store.get();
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
        if (request.douyuCookie() != null) {
            settings.setDouyuCookie(normalizeCookie(request.douyuCookie()));
        }
        if (request.huyaCookie() != null) {
            settings.setHuyaCookie(normalizeCookie(request.huyaCookie()));
        }
        return toView(store.save(settings));
    }

    public OutputFormat outputFormat() {
        return store.get().getOutputFormat();
    }

    public String fileNameTemplate() {
        return RecordingFileNames.effectiveTemplate(store.get().getFileNameTemplate());
    }

    /**
     * 页面配置优先，留空时回退到环境变量。
     */
    public String bilibiliCookie() {
        String configured = store.get().getBilibiliCookie();
        return configured == null || configured.isBlank()
                ? props.getBilibili().getCookie()
                : configured.trim();
    }

    public String douyinCookie() {
        String configured = store.get().getDouyinCookie();
        return configured == null || configured.isBlank()
                ? props.getDouyin().getCookie()
                : configured.trim();
    }

    public String douyuCookie() {
        String configured = store.get().getDouyuCookie();
        return configured == null || configured.isBlank()
                ? props.getDouyu().getCookie()
                : configured.trim();
    }

    public String huyaCookie() {
        String configured = store.get().getHuyaCookie();
        return configured == null || configured.isBlank()
                ? props.getHuya().getCookie()
                : configured.trim();
    }

    private SettingsView toView(AppSettings settings) {
        return new SettingsView(
                settings.getOutputFormat().name(),
                settings.getOutputFormat().getLabel(),
                RecordingFileNames.effectiveTemplate(settings.getFileNameTemplate()),
                settings.getBilibiliCookie(),
                settings.getDouyinCookie(),
                settings.getDouyuCookie(),
                settings.getHuyaCookie(),
                notBlank(props.getBilibili().getCookie()),
                notBlank(props.getDouyin().getCookie()),
                notBlank(props.getDouyu().getCookie()),
                notBlank(props.getHuya().getCookie()));
    }

    private static String normalizeCookie(String value) {
        return value.replace("\r", "").replace("\n", "").trim();
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }
}
