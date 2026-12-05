package com.zllcy.liverecord.web.api;

import org.springframework.http.HttpStatus;

/**
 * 带 HTTP 状态码的业务异常，前端直接展示 message。
 */
public class ApiException extends RuntimeException {

    private final HttpStatus status;

    public ApiException(HttpStatus status, String message) {
        super(message);
        this.status = status;
    }

    public HttpStatus getStatus() {
        return status;
    }
}
