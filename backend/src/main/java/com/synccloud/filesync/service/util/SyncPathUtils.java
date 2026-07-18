package com.synccloud.filesync.service.util;

import com.synccloud.filesync.service.ChunkedTransferService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.nio.file.Path;

/**
 * 同步路径工具
 */
@Slf4j
@Component
public class SyncPathUtils {

    private final ChunkedTransferService chunkedTransferService;

    public SyncPathUtils(ChunkedTransferService chunkedTransferService) {
        this.chunkedTransferService = chunkedTransferService;
    }

    /**
     * 计算文件SHA1（使用流式计算，优化内存占用）
     */
    public String calculateSHA1(Path filePath) {
        try {
            return chunkedTransferService.calculateSHA1Streaming(filePath);
        } catch (Exception e) {
            log.warn("计算SHA1失败: {}", filePath, e);
            return null;
        }
    }
}
