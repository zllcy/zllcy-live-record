package com.zllcy.liverecord.service;

import org.springframework.http.HttpStatus;

public class FfmpegUnavailableException extends RecordingException {

    public FfmpegUnavailableException(String message) {
        super(message, HttpStatus.SERVICE_UNAVAILABLE);
    }
}
