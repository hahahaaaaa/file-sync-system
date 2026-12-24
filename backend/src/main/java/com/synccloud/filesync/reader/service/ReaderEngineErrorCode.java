package com.synccloud.filesync.reader.service;

/** G25: ReturnData -> 统一错误码，前端 G36 按此分派提示与重试。 */
public final class ReaderEngineErrorCode {
    public static final String NETWORK = "NETWORK";
    public static final String BLOCKED = "BLOCKED";
    public static final String AUTH = "AUTH";
    public static final String PARSE = "PARSE";
    public static final String UNSUPPORTED = "UNSUPPORTED";
    public static final String PROFILE_UNAVAILABLE = "PROFILE_UNAVAILABLE";
    public static final String PROFILE_BUSY = "PROFILE_BUSY";
    public static final String ENGINE_TIMEOUT = "ENGINE_TIMEOUT";

    private ReaderEngineErrorCode() {
    }
}
