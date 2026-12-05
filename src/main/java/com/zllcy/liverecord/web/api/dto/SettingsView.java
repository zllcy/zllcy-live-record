package com.zllcy.liverecord.web.api.dto;

public record SettingsView(
        String outputFormat,
        String outputFormatLabel,
        String fileNameTemplate,
        String bilibiliCookie,
        String douyinCookie,
        boolean bilibiliEnvCookie,
        boolean douyinEnvCookie) {
}
