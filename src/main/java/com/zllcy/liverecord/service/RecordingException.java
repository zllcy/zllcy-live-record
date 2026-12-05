package com.zllcy.liverecord.service;

import org.springframework.http.HttpStatus;

public class RecordingException extends RuntimeException {

    private final HttpStatus status;

    public RecordingException(String message) {
        this(message, HttpStatus.INTERNAL_SERVER_ERROR);
    }

    public RecordingException(String message, HttpStatus status) {
        super(message);
        this.status = status;
    }

    public HttpStatus getStatus() {
        return status;
    }
}
