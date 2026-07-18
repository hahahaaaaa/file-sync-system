package com.synccloud.filesync.model.ratelimit;

/**
 * 重试回调接口
 */
public interface RetryCallback<T> {
    T execute() throws Exception;
}
