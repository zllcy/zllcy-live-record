package com.zllcy.liverecord.web.api.dto;

public record SettingsView(
        String outputFormat,
        String outputFormatLabel,
        String fileNameTemplate,
        String bilibiliCookie,
        String douyinCookie,
        String douyuCookie,
        String huyaCookie,
        boolean bilibiliEnvCookie,
        boolean douyinEnvCookie,
        boolean douyuEnvCookie,
        boolean huyaEnvCookie) {
}
