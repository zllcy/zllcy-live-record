package com.zllcy.liverecord.web.api.dto;

import java.util.List;

public record BatchDeleteResult(List<Long> deletedIds, List<BatchDeleteFailure> failures) {

    public record BatchDeleteFailure(Long id, String message) {
    }
}
