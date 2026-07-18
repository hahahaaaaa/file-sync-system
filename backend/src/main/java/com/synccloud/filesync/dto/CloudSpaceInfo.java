package com.synccloud.filesync.dto;

import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;
import lombok.Builder;

/**
 * 云存储空间信息DTO
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CloudSpaceInfo {
    private String provider;
    private String accountId;
    private String accountName;
    private long totalBytes;
    private long usedBytes;
    private long availableBytes;
    private double usagePercent;
    private boolean available; // 是否支持获取空间信息
    private String warning; // 告警信息

    public boolean isWarning(double threshold) {
        return available && usagePercent >= threshold;
    }
}
