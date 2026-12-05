package com.zllcy.liverecord.web.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record TaskCreateRequest(
        @NotBlank(message = "平台不能为空") String platform,
        @NotBlank(message = "直播间链接或房间号不能为空") String room,
        @Size(max = 20, message = "清晰度参数过长") String quality,
        Boolean autoRecord,
        Boolean enabled,
        @Size(max = 100, message = "名称不能超过 100 个字符") String name,
        @Size(max = 255, message = "备注不能超过 255 个字符") String remark) {
}
