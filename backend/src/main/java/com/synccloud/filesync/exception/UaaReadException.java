package com.synccloud.filesync.exception;

/**
 * 在线阅读按需入库的业务异常：带稳定的 errorCode，供前端区分
 * 「worker 未启动 / 账户不可用 / 额度不足 / 正在拉取 / 其他失败」。
 */
public class UaaReadException extends BusinessException {
    private final String errorCode;

    public UaaReadException(String message, String errorCode) {
        super(message);
        this.errorCode = errorCode;
    }

    public UaaReadException(String message, String errorCode, Throwable cause) {
        super(message, cause);
        this.errorCode = errorCode;
    }

    public String getErrorCode() {
        return errorCode;
    }
}
