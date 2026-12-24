package com.synccloud.filesync.media;

/** 媒体对象存储异常：上传 / 读取失败统一包装，便于上层记 warning 而不阻断主流程。 */
public class MediaStorageException extends RuntimeException {
    public MediaStorageException(String message, Throwable cause) {
        super(message, cause);
    }
}
