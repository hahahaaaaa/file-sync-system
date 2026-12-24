package com.synccloud.filesync.backup;

import com.synccloud.filesync.backup.dto.BackupRunView;
import com.synccloud.filesync.backup.dto.BackupScheduleView;
import com.synccloud.filesync.entity.BackupRecord;
import com.synccloud.filesync.entity.BackupScheduleConfig;
import com.synccloud.filesync.reader.dto.ReaderBackupReport;
import com.synccloud.filesync.reader.service.ReaderBackupService;
import com.synccloud.filesync.repository.BackupRecordRepository;
import com.synccloud.filesync.repository.BackupScheduleConfigRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 备份周期配置与执行（独立调度任务，与追更 / 普通采集互不影响）。
 *
 * <p>周期语义：scheduleType 只是页面预设（DAILY / WEEKLY / MONTHLY / CRON），
 * 真正触发以 cronExpression 为准；默认「每天 03:00」且默认关闭，必须手动启用。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BackupScheduleService {

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private final BackupScheduleConfigRepository configRepository;
    private final BackupRecordRepository recordRepository;
    private final ReaderBackupService backupService;

    /** 同一进程内防重入；多实例部署时由 Quartz / Redis 幂等键兜底。 */
    private final AtomicBoolean running = new AtomicBoolean(false);

    public BackupScheduleConfig loadConfig() {
        return configRepository.findById(BackupScheduleConfig.SINGLETON_ID)
                .orElseGet(() -> configRepository.save(BackupScheduleConfig.builder()
                        .id(BackupScheduleConfig.SINGLETON_ID)
                        .build()));
    }

    public BackupScheduleView view() {
        BackupScheduleConfig config = loadConfig();
        return new BackupScheduleView(
                config.getEnabled(), config.getScheduleType(), config.getCronExpression(),
                config.getAccountRef(), config.getProvider(), config.getSource(),
                "backupScheduleJob",
                config.getPrefix(), config.getAccountSegmentEnabled(), config.getDateSegmentEnabled(),
                config.getRetentionCount(), config.getRetryMax(), config.getRetryBackoffBaseMs(),
                config.getLastRunAt(), config.getLastResult(), config.getLastFailureReason(),
                config.getLastPackageSize(),
                nextRunAt(config));
    }

    @Transactional
    public BackupScheduleView save(BackupScheduleView request) {
        BackupScheduleConfig config = loadConfig();
        if (request.scheduleType() != null) {
            config.setScheduleType(normalizeType(request.scheduleType()));
        }
        if (request.cronExpression() != null) {
            config.setCronExpression(normalizeCron(request.cronExpression()));
        }
        if (request.accountRef() != null) {
            config.setAccountRef(request.accountRef().isBlank() ? null : request.accountRef().trim());
            if (config.getAccountRef() != null) {
                BackupAccountRef ref = BackupAccountRef.decode(config.getAccountRef());
                config.setProvider(ref.provider());
                config.setSource(ref.source());
            } else {
                config.setProvider(null);
                config.setSource(null);
            }
        }
        if (request.prefix() != null) {
            config.setPrefix(request.prefix());
        }
        if (request.accountSegmentEnabled() != null) {
            config.setAccountSegmentEnabled(request.accountSegmentEnabled());
        }
        if (request.dateSegmentEnabled() != null) {
            config.setDateSegmentEnabled(request.dateSegmentEnabled());
        }
        if (request.retentionCount() != null) {
            config.setRetentionCount(Math.max(0, Math.min(100, request.retentionCount())));
        }
        if (request.retryMax() != null) {
            config.setRetryMax(Math.max(0, Math.min(5, request.retryMax())));
        }
        if (request.retryBackoffBaseMs() != null) {
            config.setRetryBackoffBaseMs(Math.max(200, request.retryBackoffBaseMs()));
        }
        if (request.enabled() != null) {
            config.setEnabled(request.enabled());
        }
        if (Boolean.TRUE.equals(config.getEnabled()) && config.getAccountRef() == null) {
            throw new com.synccloud.filesync.exception.BusinessException("启用周期备份前请先选择备份目标云账户");
        }
        configRepository.save(config);
        return view();
    }

    public List<BackupRunView> runs(int page, int size) {
        Page<BackupRecord> records = recordRepository.findAllByOrderByCreatedAtDesc(
                PageRequest.of(Math.max(0, page - 1), Math.min(100, Math.max(1, size))));
        return records.getContent().stream()
                .map(r -> new BackupRunView(r.getId(), r.getTriggerType(), r.getStatus(), r.getAccountRef(),
                        r.getProvider(), r.getRemoteKey(), r.getSizeBytes(), r.getErrorMessage(), r.getCreatedAt()))
                .toList();
    }

    /**
     * 执行一次备份：周期任务与「立即执行」共用同一口径（导出 v3 包 → 上传 → 保留清理 → 记执行结果）。
     *
     * @param triggerType SCHEDULED / MANUAL
     */
    public ReaderBackupReport.UploadResult execute(String triggerType) {
        BackupScheduleConfig config = loadConfig();
        if ("SCHEDULED".equalsIgnoreCase(triggerType) && !Boolean.TRUE.equals(config.getEnabled())) {
            return null;
        }
        if (config.getAccountRef() == null || config.getAccountRef().isBlank()) {
            throw new com.synccloud.filesync.exception.BusinessException("未配置备份目标云账户");
        }
        if (!running.compareAndSet(false, true)) {
            log.info("备份任务正在执行，跳过本轮触发 triggerType={}", triggerType);
            return null;
        }
        try {
            ReaderBackupReport.UploadResult result = backupService.upload(
                    config.getAccountRef(), null, config.getPrefix(),
                    config.getAccountSegmentEnabled(), config.getDateSegmentEnabled(),
                    config.getRetentionCount());
            config.setLastRunAt(LocalDateTime.now());
            config.setLastResult("SUCCESS");
            config.setLastFailureReason(null);
            config.setLastPackageSize(result.size());
            configRepository.save(config);
            return result;
        } catch (Exception e) {
            config.setLastRunAt(LocalDateTime.now());
            config.setLastResult("FAILED");
            config.setLastFailureReason(truncate(e.getMessage(), 1000));
            configRepository.save(config);
            throw e;
        } finally {
            running.set(false);
        }
    }

    /** 调度入口：仅当已启用且到达下次执行时间时执行。 */
    public void tick() {
        BackupScheduleConfig config;
        try {
            config = loadConfig();
        } catch (Exception e) {
            log.warn("读取备份周期配置失败: {}", e.getMessage());
            return;
        }
        if (!Boolean.TRUE.equals(config.getEnabled()) || config.getAccountRef() == null) {
            return;
        }
        LocalDateTime next = nextRunAt(config);
        if (next != null && next.isAfter(LocalDateTime.now())) {
            return;
        }
        try {
            ReaderBackupReport.UploadResult result = execute("SCHEDULED");
            if (result != null) {
                log.info("周期备份完成 key={} size={}", result.key(), result.size());
            }
        } catch (Exception e) {
            log.warn("周期备份失败: {}", e.getMessage());
        }
    }

    private LocalDateTime nextRunAt(BackupScheduleConfig config) {
        if (!Boolean.TRUE.equals(config.getEnabled())) {
            return null;
        }
        try {
            CronExpression expression = CronExpression.parse(normalizeCron(config.getCronExpression()));
            LocalDateTime base = config.getLastRunAt() == null ? LocalDateTime.now() : config.getLastRunAt();
            ZonedDateTime next = expression.next(base.atZone(ZONE));
            return next == null ? null : next.toLocalDateTime();
        } catch (Exception e) {
            log.warn("备份 cron 解析失败: {}", e.getMessage());
            return null;
        }
    }

    private static String normalizeType(String type) {
        String value = type == null ? "DAILY" : type.trim().toUpperCase();
        return switch (value) {
            case "DAILY", "WEEKLY", "MONTHLY", "CRON" -> value;
            default -> "DAILY";
        };
    }

    private static String normalizeCron(String cron) {
        if (cron == null || cron.isBlank()) {
            return "0 0 3 * * ?";
        }
        String value = cron.trim();
        try {
            CronExpression.parse(value);
            return value;
        } catch (Exception e) {
            throw new com.synccloud.filesync.exception.BusinessException("cron 表达式不合法: " + cron);
        }
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }
}
