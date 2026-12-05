package com.zllcy.liverecord.web.api.dto;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import java.util.List;

public record BatchDeleteRequest(
        @NotEmpty(message = "请选择要删除的文件")
        List<@NotNull(message = "文件 ID 不能为空") Long> ids) {
}
