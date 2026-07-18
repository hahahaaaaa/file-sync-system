package com.synccloud.filesync.service.cloud.baidu;

import org.springframework.stereotype.Component;

/**
 * 百度网盘上传重试策略
 */
@Component
public class BaiduUploadRetryPolicy {

    public boolean shouldRetryBaiduPcsUpload(String message) {
        if (message == null || message.isBlank()) return false;
        if (message.contains("HTTP 503")) return true;
        if (message.contains("HTTP 429")) return true;
        if (message.contains("\"error_code\":31212")) return true;
        if (message.contains("service unavilable")) return true;
        return false;
    }
}
