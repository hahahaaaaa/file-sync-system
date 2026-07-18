package com.synccloud.filesync.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.synccloud.filesync.client.BaiduPanApiClient;
import com.synccloud.filesync.client.Cloud115ApiClient;
import com.synccloud.filesync.dto.CloudSpaceInfo;
import com.synccloud.filesync.entity.CloudAccount;
import com.synccloud.filesync.entity.OAuthToken;
import com.synccloud.filesync.storage.StorageProvider;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * 云存储空间监控服务
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CloudSpaceService {

    private final Cloud115ApiClient cloud115ApiClient;
    private final BaiduPanApiClient baiduPanApiClient;
    private final OAuthService oAuthService;
    private final CloudAccountService cloudAccountService;

    /**
     * 获取指定账号的空间信息
     */
    public CloudSpaceInfo getSpaceInfo(StorageProvider provider, String accountId) {
        try {
            return switch (provider) {
                case CLOUD115 -> get115SpaceInfo(accountId);
                case BAIDU_PAN -> getBaiduPanSpaceInfo(accountId);
                case ALIYUN_OSS, TENCENT_COS, AWS_S3 -> getObjectStorageSpaceInfo(provider, accountId);
                default -> CloudSpaceInfo.builder()
                        .provider(provider != null ? provider.name() : "UNKNOWN")
                        .accountId(accountId)
                        .available(false)
                        .build();
            };
        } catch (Exception e) {
            log.warn("获取云存储空间信息失败: provider={}, accountId={}", provider, accountId, e);
            return CloudSpaceInfo.builder()
                    .provider(provider != null ? provider.name() : "UNKNOWN")
                    .accountId(accountId)
                    .available(false)
                    .warning("获取失败: " + e.getMessage())
                    .build();
        }
    }

    /**
     * 获取所有账号的空间信息
     */
    public List<CloudSpaceInfo> getAllSpaceInfo() {
        List<CloudSpaceInfo> result = new ArrayList<>();

        // 115网盘
        try {
            OAuthToken active115 = oAuthService.getActiveToken(StorageProvider.CLOUD115).orElse(null);
            log.info("获取115网盘Token: {}", active115 != null ? active115.getAccountId() : "null");
            if (active115 != null) {
                result.add(get115SpaceInfo(active115.getAccountId()));
            }
        } catch (Exception e) {
            log.debug("获取115空间信息失败: {}", e.getMessage());
        }

        // 百度网盘
        try {
            OAuthToken activeBaidu = oAuthService.getActiveToken(StorageProvider.BAIDU_PAN).orElse(null);
            log.info("获取百度网盘Token: {}", activeBaidu != null ? activeBaidu.getAccountId() : "null");
            if (activeBaidu != null) {
                result.add(getBaiduPanSpaceInfo(activeBaidu.getAccountId()));
            }
        } catch (Exception e) {
            log.warn("获取百度网盘空间信息失败: {}", e.getMessage(), e);
        }

        // 对象存储账号
        try {
            for (CloudAccount acc : cloudAccountService.list(null, true)) {
                if (acc.getProvider() == StorageProvider.ALIYUN_OSS ||
                    acc.getProvider() == StorageProvider.TENCENT_COS ||
                    acc.getProvider() == StorageProvider.AWS_S3) {
                    result.add(getObjectStorageSpaceInfo(acc.getProvider(), String.valueOf(acc.getId())));
                }
            }
        } catch (Exception e) {
            log.debug("获取对象存储空间信息失败: {}", e.getMessage());
        }

        return result;
    }

    /**
     * 获取空间不足告警
     */
    public List<CloudSpaceInfo> getSpaceWarnings(double thresholdPercent) {
        List<CloudSpaceInfo> all = getAllSpaceInfo();
        List<CloudSpaceInfo> warnings = all.stream()
                .filter(info -> info.isWarning(thresholdPercent))
                .peek(info -> info.setWarning("存储空间使用率已达 " + String.format("%.1f", info.getUsagePercent()) + "%，超过告警阈值 " + thresholdPercent + "%"))
                .toList();
        if (!warnings.isEmpty()) {
            log.warn("云存储空间告警: 共 {} 个账号超过阈值 {}%", warnings.size(), thresholdPercent);
            for (CloudSpaceInfo w : warnings) {
                log.warn("  - {} ({}): 使用率 {}%", w.getAccountName(), w.getProvider(), w.getUsagePercent());
            }
        }
        return warnings;
    }

    private CloudSpaceInfo get115SpaceInfo(String accountId) throws Exception {
        JsonNode node = cloud115ApiClient.getUserInfo();
        // 115 API 返回: {state: true, data: {user_id, user_name, rt_space_info: {all_total: {size, size_format}, all_use: {size, size_format}, ...}, vip_info: {level_name, expire}}}
        JsonNode spaceInfo = node.has("data") ? node.get("data") : node;
        JsonNode rtSpace = spaceInfo.has("rt_space_info") ? spaceInfo.get("rt_space_info") : null;

        if (rtSpace != null && rtSpace.has("all_total") && rtSpace.has("all_use")) {
            JsonNode totalNode = rtSpace.get("all_total");
            JsonNode useNode = rtSpace.get("all_use");
            long total = totalNode.has("size") ? totalNode.get("size").asLong(0) : 0;
            long used = useNode.has("size") ? useNode.get("size").asLong(0) : 0;
            double percent = total > 0 ? (double) used / total * 100 : 0;

            return CloudSpaceInfo.builder()
                    .provider("CLOUD115")
                    .accountId(accountId)
                    .accountName("115网盘")
                    .totalBytes(total)
                    .usedBytes(used)
                    .availableBytes(Math.max(0, total - used))
                    .usagePercent(Math.round(percent * 10.0) / 10.0)
                    .available(true)
                    .build();
        }

        return CloudSpaceInfo.builder()
                .provider("CLOUD115")
                .accountId(accountId)
                .accountName("115网盘")
                .available(false)
                .warning("115网盘空间信息获取失败")
                .build();
    }

    private CloudSpaceInfo getBaiduPanSpaceInfo(String accountId) throws Exception {
        // 尝试解析 accountId 为 Long，如果失败则使用 null
        Long accountIdLong = null;
        if (accountId != null && !accountId.isBlank()) {
            try {
                accountIdLong = Long.parseLong(accountId);
            } catch (NumberFormatException e) {
                log.debug("百度网盘 accountId 不是数字格式: {}, 将使用默认账号", accountId);
            }
        }
        JsonNode quotaNode = baiduPanApiClient.quota(1, 1, accountIdLong);
        long total = quotaNode.has("total") ? quotaNode.get("total").asLong(0) : 0;
        long used = quotaNode.has("used") ? quotaNode.get("used").asLong(0) : 0;
        double percent = total > 0 ? (double) used / total * 100 : 0;

        return CloudSpaceInfo.builder()
                .provider("BAIDU_PAN")
                .accountId(accountId)
                .accountName("百度网盘")
                .totalBytes(total)
                .usedBytes(used)
                .availableBytes(Math.max(0, total - used))
                .usagePercent(Math.round(percent * 10.0) / 10.0)
                .available(true)
                .build();
    }

    private CloudSpaceInfo getObjectStorageSpaceInfo(StorageProvider provider, String accountId) {
        Long accountIdLong = null;
        try {
            accountIdLong = Long.parseLong(accountId);
        } catch (NumberFormatException e) {
            log.warn("无效的账号ID: {}", accountId);
            return createUnsupportedSpaceInfo(provider, accountId);
        }

        CloudAccount account = cloudAccountService.get(accountIdLong).orElse(null);
        if (account == null) {
            return createUnsupportedSpaceInfo(provider, accountId);
        }

        // 对象存储通常为按量付费，没有固定容量限制
        // 返回基本信息，表示服务可用但无容量限制
        String name = switch (provider) {
            case ALIYUN_OSS -> "阿里云OSS";
            case TENCENT_COS -> "腾讯云COS";
            case AWS_S3 -> "AWS S3";
            default -> provider != null ? provider.name() : "Unknown";
        };
        
        return CloudSpaceInfo.builder()
                .provider(provider != null ? provider.name() : "UNKNOWN")
                .accountId(accountId)
                .accountName(account.getName() != null ? account.getName() : name)
                .totalBytes(0)
                .usedBytes(0)
                .availableBytes(0)
                .usagePercent(0)
                .available(true)
                .warning(name + " 为按量付费存储，无固定容量限制")
                .build();
    }

    private CloudSpaceInfo createUnsupportedSpaceInfo(StorageProvider provider, String accountId) {
        String name = switch (provider) {
            case ALIYUN_OSS -> "阿里云OSS";
            case TENCENT_COS -> "腾讯云COS";
            case AWS_S3 -> "AWS S3";
            default -> provider != null ? provider.name() : "Unknown";
        };
        return CloudSpaceInfo.builder()
                .provider(provider != null ? provider.name() : "UNKNOWN")
                .accountId(accountId)
                .accountName(name)
                .available(false)
                .warning(name + " 账号信息获取失败")
                .build();
    }
}
