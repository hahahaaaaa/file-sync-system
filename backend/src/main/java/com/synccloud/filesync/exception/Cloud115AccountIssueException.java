package com.synccloud.filesync.exception;

import lombok.Getter;

@Getter
public class Cloud115AccountIssueException extends BusinessException {
    private final String errorCode;
    private final String captchaUrl;

    public Cloud115AccountIssueException(String message, String errorCode, String captchaUrl) {
        super(message);
        this.errorCode = errorCode;
        this.captchaUrl = captchaUrl;
    }
}

