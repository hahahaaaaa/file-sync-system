package com.synccloud.filesync.service;

import com.synccloud.filesync.dto.CrawlerUsageReportRequest;
import com.synccloud.filesync.entity.CrawlerSiteAccount;
import com.synccloud.filesync.entity.CrawlerSiteDomain;
import com.synccloud.filesync.entity.CrawlerSiteTypeConfig;
import com.synccloud.filesync.entity.CrawlerTask;
import com.synccloud.filesync.repository.CrawlerSiteAccountRepository;
import com.synccloud.filesync.repository.CrawlerSiteDomainRepository;
import com.synccloud.filesync.repository.CrawlerSiteTypeConfigRepository;
import com.synccloud.filesync.repository.CrawlerTaskRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

@Slf4j
@Service
@RequiredArgsConstructor
public class CrawlerSiteUsageService {
    private final CrawlerSiteAccountRepository accountRepository;
    private final CrawlerSiteDomainRepository domainRepository;
    private final CrawlerSiteTypeConfigRepository typeConfigRepository;
    private final CrawlerTaskRepository taskRepository;
    private final CrawlerQuotaMeterService quotaMeterService;

    @Transactional
    public void report(CrawlerUsageReportRequest request) {
        if (request == null) {
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        CrawlerSiteAccount account = request.getAccountId() == null ? null
                : accountRepository.findById(request.getAccountId()).orElse(null);
        CrawlerSiteDomain domain = request.getDomainUrl() == null || request.getSiteCode() == null ? null
                : domainRepository.findBySiteCodeAndUrl(request.getSiteCode(), request.getDomainUrl()).orElse(null);
        String outcome = request.getOutcome() == null ? "UNKNOWN" : request.getOutcome().trim().toUpperCase();
        // 自有每日额度用尽不是 UAA 侧故障：不改状态、不计失败、不刷 last_used_at
        boolean dailyQuotaOutcome = "DAILY_QUOTA_EXHAUSTED".equals(outcome);

        if (account != null) {
            if (!dailyQuotaOutcome) {
                account.setLastUsedAt(now);
            }
            if (request.getErrorCode() != null) {
                account.setLastErrorCode(trim(request.getErrorCode()));
            }
            switch (outcome) {
                case "SUCCESS" -> {
                    account.setFailureCount(0);
                    account.setCooldownUntil(null);
                    if (account.getStatus() != CrawlerSiteAccount.Status.DISABLED) {
                        account.setStatus(CrawlerSiteAccount.Status.ACTIVE);
                    }
                    account.setLastError(null);
                    // 成功一次即视为恢复：清掉 DAILY_LIMIT / LOGIN_FAILED 这类旧错误码，
                    // 否则页面会一直显示「额度用尽」，即使当天额度已经重置。
                    account.setLastErrorCode(null);
                }
                case "LOGIN_FAILED" -> {
                    int failures = (account.getFailureCount() == null ? 0 : account.getFailureCount()) + 1;
                    account.setFailureCount(failures);
                    account.setLastError(trim(request.getMessage()));
                    // 账号密码错误/登录失效不会自愈：直接冷却，不要再让它被反复选中
                    // （之前要等 failureThreshold 次才 COOLING，期间追更/采集会一直撞它）。
                    CrawlerSiteTypeConfig config = configFor(account.getSiteCode());
                    account.setStatus(CrawlerSiteAccount.Status.COOLING);
                    account.setCooldownUntil(now.plusMinutes(config.getCooldownMinutes()));
                }
                case "ACCOUNT_BANNED" -> {
                    account.setStatus(CrawlerSiteAccount.Status.DISABLED);
                    account.setLastError(trim(request.getMessage()));
                }
                case "QUOTA_EXHAUSTED" -> {
                    CrawlerSiteTypeConfig config = configFor(account.getSiteCode());
                    account.setStatus(CrawlerSiteAccount.Status.COOLING);
                    account.setCooldownUntil(now.plusMinutes(config.getQuotaCooldownMinutes()));
                    account.setLastError(trim(request.getMessage()));
                }
                case "DAILY_QUOTA_EXHAUSTED" -> {
                    // 自有每日额度：自然日重置，不是冷却；也不参与失败计数
                    account.setLastErrorCode("DAILY_LIMIT");
                    account.setLastError(trim(request.getMessage()));
                }
                case "VERIFICATION_REQUIRED", "VERIFICATION_FAILED" -> {
                    // 478 图形验证码（需求 3.1 注）：UAA 侧无法自动恢复，必须人工提交一次图形码。
                    // 置标记后 worker 暂停任务，页面「图形验证」列提示待提交；提交成功再清掉。
                    account.setCaptchaRequired(Boolean.TRUE);
                    if (account.getCaptchaRequiredAt() == null) {
                        account.setCaptchaRequiredAt(now);
                    }
                    account.setLastErrorCode("478");
                    account.setLastError(trim(request.getMessage()));
                }
                case "VERIFICATION_PASSED" -> {
                    // 人工已提交图形码：解除待验证标记，账户重新回到自动采集。
                    account.setCaptchaRequired(Boolean.FALSE);
                    account.setCaptchaRequiredAt(null);
                    account.setCaptchaVerifiedAt(now);
                    account.setLastErrorCode(null);
                    account.setLastError(null);
                }
                case "UNKNOWN" -> account.setLastError(trim(request.getMessage()));
                default -> {
                    // TOKEN_REJECTED / VIEWID_DENIED: 只记录错误码，不改状态。
                }
            }
            accountRepository.save(account);
        }

        if (domain != null) {
            if ("SUCCESS".equals(outcome) || "QUOTA_EXHAUSTED".equals(outcome)) {
                domain.setLastOkAt(now);
                domain.setLastError(null);
            } else if (!"TOKEN_REJECTED".equals(outcome) && !"VIEWID_DENIED".equals(outcome)
                    && !dailyQuotaOutcome) {
                domain.setLastError(trim(request.getMessage() == null ? request.getErrorCode() : request.getMessage()));
            }
            domainRepository.save(domain);
        }

        if (request.getTaskId() != null) {
            taskRepository.findById(request.getTaskId()).ifPresent(task -> {
                if (account != null) {
                    task.setUsedAccountId(account.getId());
                    task.setUsedAccountLabel(account.getLabel());
                }
                if (request.getDomainUrl() != null) {
                    task.setUsedDomain(request.getDomainUrl());
                }
                taskRepository.save(task);
            });
        }

        // F6.2 实时计量：每采集完一章即时累加并主动推送（追更 / 普通采集 / 手动重抓共用同一额度池）。
        // 只在成功时计量展示，正文额度由独立的预留接口管理。
        if ("SUCCESS".equals(outcome) && account != null) {
            String taskSource = null;
            String contentType = null;
            if (request.getTaskId() != null) {
                var task = taskRepository.findById(request.getTaskId()).orElse(null);
                if (task != null) {
                    taskSource = task.getTaskSource();
                    contentType = task.getContentType();
                }
            }
            quotaMeterService.onChapterCompleted(
                    request.getSiteCode() == null ? account.getSiteCode() : request.getSiteCode(),
                    account.getId(), request.getTaskId(), taskSource, contentType);
        }
    }

    private CrawlerSiteTypeConfig configFor(String siteCode) {
        String adapter = siteCode;
        // 当前 UAA 的账号只属于 uaa；按账号站点 code 取不到时回退默认阈值。
        return typeConfigRepository.findById(adapter)
                .orElseGet(() -> CrawlerSiteTypeConfig.builder()
                        .adapter(adapter)
                        .failureThreshold(3)
                        .cooldownMinutes(10)
                        .quotaCooldownMinutes(30)
                        .build());
    }

    private String trim(String value) {
        if (value == null) {
            return null;
        }
        String text = value.trim();
        return text.isEmpty() ? null : text.substring(0, Math.min(text.length(), 1000));
    }
}
