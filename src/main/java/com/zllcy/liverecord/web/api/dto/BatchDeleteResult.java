package com.zllcy.liverecord.web.api.dto;

import java.util.List;

public record BatchDeleteResult(List<String> deletedIds, List<BatchDeleteFailure> failures) {

    public record BatchDeleteFailure(String id, String message) {
    }
}
