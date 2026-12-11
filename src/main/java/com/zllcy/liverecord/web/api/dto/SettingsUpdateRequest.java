package com.zllcy.liverecord.web.api.dto;

import jakarta.validation.constraints.Size;

public record SettingsUpdateRequest(
        @Size(max = 32, message = "录制格式不合法")
        String outputFormat,

        @Size(max = 200, message = "文件名格式不能超过 200 个字符")
        String fileNameTemplate,

        @Size(max = 8192, message = "B站 Cookie 内容过长")
        String bilibiliCookie,

        @Size(max = 8192, message = "抖音 Cookie 内容过长")
        String douyinCookie,

        @Size(max = 8192, message = "斗鱼 Cookie 内容过长")
        String douyuCookie,

        @Size(max = 8192, message = "虎牙 Cookie 内容过长")
        String huyaCookie) {
}
