package com.synccloud.filesync.service;

import com.synccloud.filesync.entity.FollowGlobalConfig;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.FollowGlobalConfigRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 追更全局配置：默认周期、批次上限、重试 / 退避 / 并发 / 超限行为（D17 / D20 / D21）。
 * 默认串行（并发 1）、默认 60 分钟检查一次、默认超限跳过本轮。
 */
@Service
@RequiredArgsConstructor
public class FollowConfigService {

    private final FollowGlobalConfigRepository repository;

    public FollowGlobalConfig load() {
        return repository.findById(FollowGlobalConfig.SINGLETON_ID)
                .orElseGet(() -> repository.save(FollowGlobalConfig.builder()
                        .id(FollowGlobalConfig.SINGLETON_ID)
                        .build()));
    }

    @Transactional
    public FollowGlobalConfig save(FollowGlobalConfig request) {
        FollowGlobalConfig config = load();
        if (request.getDefaultCron() != null && !request.getDefaultCron().isBlank()) {
            validateCron(request.getDefaultCron());
            config.setDefaultCron(request.getDefaultCron().trim());
        }
        if (request.getBatchMaxDurationMinutes() != null) {
            config.setBatchMaxDurationMinutes(clamp(request.getBatchMaxDurationMinutes(), 5, 180));
        }
        if (request.getMaxWaitMinutes() != null) {
            config.setMaxWaitMinutes(clamp(request.getMaxWaitMinutes(), 5, 180));
        }
        if (request.getRetryMax() != null) {
            config.setRetryMax(clamp(request.getRetryMax(), 0, 5));
        }
        if (request.getRetryBackoffSeconds() != null && !request.getRetryBackoffSeconds().isBlank()) {
            config.setRetryBackoffSeconds(request.getRetryBackoffSeconds().trim());
        }
        if (request.getConcurrencyLimit() != null) {
            // 默认 1（串行）；可配 1~8，上限与策略可调但默认仍串行
            config.setConcurrencyLimit(clamp(request.getConcurrencyLimit(), 1, 8));
        }
        if (request.getOverLimitAction() != null) {
            String action = request.getOverLimitAction().trim().toUpperCase();
            if (!FollowGlobalConfig.OVER_LIMIT_SKIP.equals(action)
                    && !FollowGlobalConfig.OVER_LIMIT_PAUSE.equals(action)) {
                throw new BusinessException("超限行为不合法: " + request.getOverLimitAction());
            }
            config.setOverLimitAction(action);
        }
        if (request.getSingleCheckTimeoutSeconds() != null) {
            config.setSingleCheckTimeoutSeconds(clamp(request.getSingleCheckTimeoutSeconds(), 10, 600));
        }
        return repository.save(config);
    }

    /** 单本周期覆盖优先，其次全局默认。 */
    public CronExpression cronFor(String override) {
        String cron = override == null || override.isBlank() ? load().getDefaultCron() : override;
        return CronExpression.parse(cron);
    }

    private static void validateCron(String cron) {
        try {
            CronExpression.parse(cron);
        } catch (Exception e) {
            throw new BusinessException("追更 cron 表达式不合法: " + cron);
        }
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
