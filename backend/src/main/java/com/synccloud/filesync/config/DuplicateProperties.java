package com.synccloud.filesync.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * 重复检测配置
 */
@Data
@Configuration
@ConfigurationProperties(prefix = "duplicate")
public class DuplicateProperties {

    private boolean checkByName = false;
    private boolean checkBySize = true;
    private boolean checkByCode = true;
    private boolean checkBySha1 = true;
    private double nameSimilarityThreshold = 0.9;
    private String codePattern = "([A-Za-z]+-\\d+)";

    // 获取文件详情配置（全局默认）
    private boolean fetchFileDetails = true; // 是否获取文件详情（调用API获取file_id等详细信息）
}
