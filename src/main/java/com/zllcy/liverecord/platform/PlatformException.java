package com.zllcy.liverecord.platform;

/**
 * 平台接口调用失败（网络错误、风控、数据异常等）。
 */
public class PlatformException extends RuntimeException {

    public PlatformException(String message) {
        super(message);
    }

    public PlatformException(String message, Throwable cause) {
        super(message, cause);
    }
}
