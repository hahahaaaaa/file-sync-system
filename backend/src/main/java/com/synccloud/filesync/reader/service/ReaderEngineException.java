package com.synccloud.filesync.reader.service;

/** 引擎失败统一异常；Controller 转成 ApiResponse.error(message, errorCode)。 */
public class ReaderEngineException extends RuntimeException {
    private final String errorCode;

    public ReaderEngineException(String errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    public ReaderEngineException(String errorCode, String message, Throwable cause) {
        super(message, cause);
        this.errorCode = errorCode;
    }

    public String getErrorCode() {
        return errorCode;
    }
}
