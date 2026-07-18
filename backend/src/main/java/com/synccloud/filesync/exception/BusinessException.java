package com.synccloud.filesync.exception;

/**
 * 业务异常
 *
 * @author VideoWeixin
 */
public class BusinessException extends RuntimeException {

    public BusinessException(String message) {
        super(message);
    }

    public BusinessException(String message, Throwable cause) {
        super(message, cause);
    }

}

