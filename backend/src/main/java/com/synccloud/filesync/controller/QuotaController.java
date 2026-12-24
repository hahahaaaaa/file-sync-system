package com.synccloud.filesync.controller;

import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.entity.CrawlerSiteAccount;
import com.synccloud.filesync.entity.CrawlerSiteTypeConfig;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.CrawlerSiteAccountRepository;
import com.synccloud.filesync.repository.CrawlerSiteTypeConfigRepository;
import com.synccloud.filesync.service.CrawlerQuotaMeterService;
import com.synccloud.filesync.service.QuotaPushService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 站点额度接口（D1 / D2）。
 *
 * <ul>
 *   <li>{@code GET /crawler/quota/current}：今日已用 / 上限 / 剩余；</li>
 *   <li>{@code PUT /crawler/quota/config}：保存上限与冷却分钟，保存即生效（无需重启）。</li>
 * </ul>
 * 不改变 478 判定语义与每日 0:05 重置口径。
 */
@Slf4j
@RestController
@RequestMapping("/crawler/quota")
@RequiredArgsConstructor
public class QuotaController {

    private final CrawlerQuotaMeterService meterService;
    private final CrawlerSiteAccountRepository accountRepository;
    private final CrawlerSiteTypeConfigRepository typeConfigRepository;
    private final QuotaPushService pushService;

    @GetMapping("/current")
    public ApiResponse<Map<String, Object>> current(@RequestParam(defaultValue = "uaa") String siteCode,
                                                    @RequestParam(required = false) Long accountId) {
        return ApiResponse.success(meterService.current(siteCode, accountId));
    }

    /**
     * 保存额度配置：上限存 crawler_site_account，冷却分钟存 crawler_site_type_config；
     * 写完立即推送一次，让打开中的页面无需刷新即可看到新值。
     */
    @PutMapping("/config")
    public ApiResponse<Map<String, Object>> saveConfig(@RequestBody Map<String, Object> body) {
        String siteCode = body.get("siteCode") == null ? "uaa" : String.valueOf(body.get("siteCode"));
        Long accountId = longValue(body.get("accountId"));
        Integer dailyChapterLimit = intValue(body.get("dailyChapterLimit"));
        Integer quotaCooldownMinutes = intValue(body.get("quotaCooldownMinutes"));

        CrawlerSiteAccount account;
        if (accountId != null) {
            account = accountRepository.findById(accountId)
                    .orElseThrow(() -> new BusinessException("站点账户不存在: " + accountId));
        } else {
            List<CrawlerSiteAccount> accounts = accountRepository.findBySiteCodeOrderByPriorityAscIdAsc(siteCode);
            if (accounts.isEmpty()) {
                throw new BusinessException("站点账户不存在: " + siteCode);
            }
            account = accounts.get(0);
        }
        if (dailyChapterLimit != null) {
            // 0 表示不限（与既有口径一致）
            account.setDailyChapterLimit(Math.max(0, dailyChapterLimit));
        }
        // 每次配置变更自增版本，让运行中任务下一次读取就看到新值
        account.setQuotaConfigVersion((account.getQuotaConfigVersion() == null ? 0L : account.getQuotaConfigVersion()) + 1);
        accountRepository.save(account);

        if (quotaCooldownMinutes != null) {
            String adapter = siteCode == null || siteCode.isBlank() ? "uaa" : siteCode;
            CrawlerSiteTypeConfig config = typeConfigRepository.findById(adapter)
                    .orElseGet(() -> CrawlerSiteTypeConfig.builder()
                            .adapter(adapter)
                            .failureThreshold(3)
                            .cooldownMinutes(10)
                            .quotaCooldownMinutes(30)
                            .build());
            config.setQuotaCooldownMinutes(Math.max(0, quotaCooldownMinutes));
            config.setUpdatedAt(LocalDateTime.now());
            typeConfigRepository.save(config);
        }

        Map<String, Object> snapshot = meterService.current(siteCode, account.getId());
        snapshot.put("quotaConfigVersion", account.getQuotaConfigVersion());
        snapshot.put("quotaCooldownMinutes", quotaCooldownMinutes);
        pushService.push(siteCode, snapshot);
        log.info("额度配置已更新 site={} accountId={} limit={} cooldown={}",
                siteCode, account.getId(), account.getDailyChapterLimit(), quotaCooldownMinutes);
        return ApiResponse.success("已保存", snapshot);
    }

    /** 面板用：一次返回该站点所有账户的额度（含未设置上限的）。 */
    @GetMapping("/accounts")
    public ApiResponse<Map<String, Object>> accounts(@RequestParam(defaultValue = "uaa") String siteCode) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("siteCode", siteCode);
        List<Map<String, Object>> items = accountRepository.findBySiteCodeOrderByPriorityAscIdAsc(siteCode)
                .stream()
                .map(account -> {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("accountId", account.getId());
                    item.put("label", account.getLabel());
                    item.put("status", account.getStatus() == null ? null : account.getStatus().name());
                    item.put("dailyChapterLimit", account.getDailyChapterLimit());
                    item.put("todayUsed", account.getDailyUsedChapters());
                    item.put("todayRemaining", account.getDailyChapterLimit() == null
                            || account.getDailyChapterLimit() <= 0 ? null
                            : Math.max(0, account.getDailyChapterLimit()
                            - (account.getDailyUsedChapters() == null ? 0 : account.getDailyUsedChapters())));
                    item.put("quotaConfigVersion", account.getQuotaConfigVersion());
                    return item;
                })
                .toList();
        result.put("items", items);
        return ApiResponse.success(result);
    }

    private static Integer intValue(Object value) {
        if (value == null) return null;
        if (value instanceof Number n) return n.intValue();
        try {
            return Integer.parseInt(value.toString());
        } catch (Exception e) {
            return null;
        }
    }

    private static Long longValue(Object value) {
        if (value == null) return null;
        if (value instanceof Number n) return n.longValue();
        try {
            return Long.parseLong(value.toString());
        } catch (Exception e) {
            return null;
        }
    }
}
