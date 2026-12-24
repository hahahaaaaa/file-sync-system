package com.synccloud.filesync.service;

import com.synccloud.filesync.dto.CrawlerSiteAccountRequest;
import com.synccloud.filesync.entity.CrawlerSite;
import com.synccloud.filesync.entity.CrawlerSiteAccount;
import com.synccloud.filesync.entity.CrawlerSiteDomain;
import com.synccloud.filesync.entity.CrawlerSiteTypeConfig;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.CrawlerSiteAccountRepository;
import com.synccloud.filesync.repository.CrawlerSiteDomainRepository;
import com.synccloud.filesync.repository.CrawlerSiteTypeConfigRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class CrawlerSiteAccountService {
    private final CrawlerSiteAccountRepository repository;
    private final CrawlerSiteService siteService;
    private final CrawlerSiteDomainRepository domainRepository;
    private final CrawlerSiteTypeConfigRepository typeConfigRepository;
    private final CrawlerSecretService secretService;
    private final CrawlerSiteAccountDailyQuotaService quotaService;

    public List<Map<String, Object>> list(String siteCode, String status, Boolean memberChapters) {
        List<CrawlerSiteAccount> accounts;
        if (siteCode == null || siteCode.isBlank()) {
            accounts = repository.findAllByOrderBySiteCodeAscPriorityAscIdAsc();
        } else {
            accounts = repository.findBySiteCodeOrderByPriorityAscIdAsc(siteCode.trim().toLowerCase());
        }
        List<Map<String, Object>> result = new ArrayList<>();
        for (CrawlerSiteAccount account : accounts) {
            if (status != null && !status.isBlank()
                    && !account.getStatus().name().equalsIgnoreCase(status.trim())) {
                continue;
            }
            if (memberChapters != null && !memberChapters.equals(account.getMemberChapters())) {
                continue;
            }
            result.add(toMaskedView(account));
        }
        return result;
    }

    /**
     * 会员额度汇总（需求 #7）：任务页顶部卡片用。
     *
     * <p>只统计启用中的会员账户：剩余 = 日限额 - 今日已用（限额为空表示不限量，按 0 处理但标记 unlimited）。</p>
     */
    public Map<String, Object> quotaSummary(String siteCode) {
        List<CrawlerSiteAccount> accounts = siteCode == null || siteCode.isBlank()
                ? repository.findAllByOrderBySiteCodeAscPriorityAscIdAsc()
                : repository.findBySiteCodeOrderByPriorityAscIdAsc(siteCode.trim().toLowerCase());
        List<Map<String, Object>> items = new ArrayList<>();
        long totalRemaining = 0;
        LocalDate today = LocalDate.now();
        LocalDateTime nearestExpire = null;
        for (CrawlerSiteAccount account : accounts) {
            if (account.getStatus() != CrawlerSiteAccount.Status.ACTIVE || !Boolean.TRUE.equals(account.getMemberChapters())) {
                continue;
            }
            int limit = account.getDailyChapterLimit() == null ? 0 : account.getDailyChapterLimit();
            int used = account.getDailyUsedChapters() == null ? 0 : account.getDailyUsedChapters();
            // 用量日期不是今天就视为未使用（次日自动归零）
            if (account.getDailyUsageDate() == null || !today.equals(account.getDailyUsageDate())) {
                used = 0;
            }
            int remaining = account.getDailyChapterLimit() == null ? -1 : Math.max(0, limit - used);
            if (remaining > 0) {
                totalRemaining += remaining;
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("accountId", account.getId());
            item.put("siteCode", account.getSiteCode());
            item.put("label", account.getLabel());
            item.put("dailyLimit", account.getDailyChapterLimit());
            item.put("dailyUsed", used);
            item.put("remainingChapters", remaining);
            item.put("unlimited", account.getDailyChapterLimit() == null);
            item.put("vipActive", account.getVipActive());
            item.put("vipExpireAt", account.getVipExpireAt());
            items.add(item);
            if (account.getVipExpireAt() != null
                    && (nearestExpire == null || account.getVipExpireAt().isBefore(nearestExpire))) {
                nearestExpire = account.getVipExpireAt();
            }
        }
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("totalRemainingChapters", totalRemaining);
        summary.put("memberAccounts", items.size());
        summary.put("nearestExpireAt", nearestExpire);
        summary.put("accounts", items);
        return summary;
    }

    @Transactional
    public Map<String, Object> create(CrawlerSiteAccountRequest request) {        String siteCode = normalizeSiteCode(request.getSiteCode());
        CrawlerSite site = siteService.requireActiveSite(siteCode);
        requireUaaSite(site);
        CrawlerSiteAccount account = new CrawlerSiteAccount();
        account.setSiteCode(siteCode);
        apply(account, request, true);
        return toMaskedView(repository.save(account));
    }

    @Transactional
    public Map<String, Object> update(Long id, CrawlerSiteAccountRequest request) {
        CrawlerSiteAccount account = require(id);
        if (request.getSiteCode() != null
                && !normalizeSiteCode(request.getSiteCode()).equals(account.getSiteCode())) {
            throw new BusinessException("不允许修改账号所属站点");
        }
        apply(account, request, false);
        return toMaskedView(repository.save(account));
    }

    @Transactional
    public void delete(Long id) {
        repository.delete(require(id));
    }

    @Transactional
    public Map<String, Object> reset(Long id) {
        CrawlerSiteAccount account = require(id);
        account.setStatus(CrawlerSiteAccount.Status.ACTIVE);
        account.setFailureCount(0);
        account.setCooldownUntil(null);
        account.setLastErrorCode(null);
        account.setLastError(null);
        // 需求 3.1 注：人工「重置」等价于让该号重新参与采集，待提交的图形验证码标记一并清掉。
        account.setCaptchaRequired(Boolean.FALSE);
        account.setCaptchaRequiredAt(null);
        return toMaskedView(repository.save(account));
    }

    /** 供账号运维服务校验站点适配器。 */
    public CrawlerSite requireSite(String siteCode) {
        return siteService.requireActiveSite(siteCode);
    }

    /**
     * worker 用：返回账号数组 + 域名数组；游客模式不需要账号。
     * <p>
     * 自 2026-12-01（需求 3.1 / 3.2）起：
     * <ul>
     *   <li>不再按「任务是否采集会员章节」挑账号：一个任务同时拿免费账户池与会员账户池，
     *       由 worker 按章节属性（目录里的 {@code member/vip/price/limit}）自己选号；</li>
     *   <li>不再按「今日额度是否用完」过滤账号：额度只在真正取正文时校验（reserve），
     *       列表/目录/账户状态/改密都不看额度，池子里始终能看到全部可用账号。</li>
     * </ul>
     * 账户是否会员按 {@code vip_active}（取自 UAA user/info 的 isVip）自动判定，
     * 未查询过的账户按 {@code vip_expire_at} 兜底，两者都缺失时按免费账户处理（保守：只抓免费章）。
     */
    @Transactional(readOnly = true)
    public Map<String, Object> internal(String siteCode, Boolean memberChapters) {
        return internal(siteCode, memberChapters, null);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> internal(String siteCode, Boolean memberChapters, Long readAccountId) {
        CrawlerSite site = siteService.requireActiveSite(siteCode);
        if (!"uaa".equals(site.getAdapter())) {
            throw new BusinessException("站点账户只对 UAA 生效: " + site.getCode());
        }
        // memberChapters=false 仍保留：站点级游客模式（不登录、随机 viewId）。
        boolean guestMode = Boolean.FALSE.equals(memberChapters);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("siteCode", site.getCode());
        result.put("adapter", site.getAdapter());
        result.put("guestMode", guestMode);

        List<Map<String, Object>> accounts = new ArrayList<>();
        List<Map<String, Object>> unavailable = new ArrayList<>();
        List<Map<String, Object>> freeAccounts = new ArrayList<>();
        List<Map<String, Object>> memberAccounts = new ArrayList<>();
        if (!guestMode) {
            for (CrawlerSiteAccount account : repository.findBySiteCodeOrderByPriorityAscIdAsc(site.getCode())) {
                // 采集游客开关不限制在线阅读选中的账户，其他游客账户不参与自动换号。
                boolean selectedForReading = readAccountId != null && readAccountId.equals(account.getId())
                        && account.getEncryptedPassword() != null && !account.getEncryptedPassword().isBlank();
                if (Boolean.FALSE.equals(account.getMemberChapters()) && !selectedForReading) {
                    unavailable.add(unavailableItem(account, "GUEST_MODE"));
                    continue;
                }
                if (account.getStatus() != CrawlerSiteAccount.Status.ACTIVE) {
                    unavailable.add(unavailableItem(account, account.getLastErrorCode()));
                    continue;
                }
                Map<String, Object> item = toWorkerItem(account);
                accounts.add(item);
                if (Boolean.TRUE.equals(item.get("member"))) {
                    memberAccounts.add(item);
                } else {
                    freeAccounts.add(item);
                }
            }
        }
        result.put("accounts", accounts);
        result.put("freeAccounts", freeAccounts);
        result.put("memberAccounts", memberAccounts);
        result.put("unavailable", unavailable);
        result.put("domains", domainMap(site.getCode()));
        result.put("config", configMap(site.getAdapter()));
        return result;
    }

    /**
     * 账户是否会员：优先采信 UAA user/info 的 isVip（vip_active），
     * 没查过时按 vip_expire_at 是否未过期兜底，都没有则按免费账户。
     */
    public static boolean isMemberAccount(CrawlerSiteAccount account) {
        if (account == null) {
            return false;
        }
        if (account.getVipActive() != null) {
            return account.getVipActive();
        }
        return account.getVipExpireAt() != null && account.getVipExpireAt().isAfter(LocalDateTime.now());
    }

    private Map<String, Object> toWorkerItem(CrawlerSiteAccount account) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", account.getId());
        item.put("label", account.getLabel());
        item.put("loginName", account.getLoginName());
        item.put("password", secretService.decrypt(account.getEncryptedPassword()));
        item.put("priority", account.getPriority());
        item.put("status", account.getStatus().name());
        item.put("memberChapters", account.getMemberChapters());
        // member 是「账户是否会员」：worker 据此决定它进免费章节池还是会员章节池。
        item.put("member", isMemberAccount(account));
        item.put("vipActive", account.getVipActive());
        item.put("vipExpireAt", account.getVipExpireAt());
        item.put("vipCheckedAt", account.getVipCheckedAt());
        // 478 图形验证：true 表示该账户撞过 478 且尚未人工提交验证码。
        item.put("captchaRequired", Boolean.TRUE.equals(account.getCaptchaRequired()));
        item.put("captchaRequiredAt", account.getCaptchaRequiredAt());
        putQuotaFields(item, account);
        return item;
    }

    private Map<String, Object> unavailableItem(CrawlerSiteAccount account, String reason) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", account.getId());
        item.put("label", account.getLabel());
        item.put("status", account.getStatus().name());
        item.put("cooldownUntil", account.getCooldownUntil());
        item.put("reason", reason);
        item.put("member", isMemberAccount(account));
        return item;
    }

    public CrawlerSiteAccount require(Long id) {
        return repository.findById(id)
                .orElseThrow(() -> new BusinessException("站点账户不存在: " + id));
    }

    public CrawlerSiteAccount.Status parseStatus(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return CrawlerSiteAccount.Status.valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new BusinessException("账号状态不合法: " + value);
        }
    }

    private void apply(CrawlerSiteAccount account, CrawlerSiteAccountRequest request, boolean creating) {
        String label = trimToNull(request.getLabel());
        if (label == null) {
            throw new BusinessException("账号标识不能为空");
        }
        String loginName = trimToNull(request.getLoginName());
        if (loginName == null) {
            throw new BusinessException("登录名不能为空");
        }
        account.setLabel(label);
        account.setLoginName(loginName);
        if (request.getMemberChapters() != null) {
            account.setMemberChapters(request.getMemberChapters());
        }
        if (request.getPriority() != null) {
            account.setPriority(Math.max(0, request.getPriority()));
        }
        if (request.getPassword() != null && !request.getPassword().isBlank()) {
            account.setEncryptedPassword(secretService.encrypt(request.getPassword()));
        } else if (creating) {
            throw new BusinessException("新增账号时密码不能为空");
        }
        if (request.getStatus() != null) {
            if (request.getStatus() == CrawlerSiteAccount.Status.COOLING) {
                throw new BusinessException("COOLING 由系统维护，不能手工设置");
            }
            account.setStatus(request.getStatus());
        }
        if (request.getDailyChapterLimit() != null) {
            int limit = request.getDailyChapterLimit();
            if (limit < 0 || limit > CrawlerSiteAccountDailyQuotaService.MAX_DAILY_CHAPTER_LIMIT) {
                throw new BusinessException("每日章节额度需在 0-" 
                        + CrawlerSiteAccountDailyQuotaService.MAX_DAILY_CHAPTER_LIMIT + " 之间");
            }
            account.setDailyChapterLimit(limit == 0 ? null : limit);
        }
    }

    /** 单账户视图（重置额度接口返回最新值用）。 */
    public Map<String, Object> get(Long id) {
        return toMaskedView(require(id));
    }

    private Map<String, Object> toMaskedView(CrawlerSiteAccount account) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", account.getId());
        view.put("siteCode", account.getSiteCode());
        view.put("label", account.getLabel());
        view.put("loginName", account.getLoginName());
        view.put("priority", account.getPriority());
        view.put("status", account.getStatus() == null ? null : account.getStatus().name());
        view.put("failureCount", account.getFailureCount());
        view.put("cooldownUntil", account.getCooldownUntil());
        view.put("lastUsedAt", account.getLastUsedAt());
        view.put("lastErrorCode", account.getLastErrorCode());
        view.put("memberChapters", account.getMemberChapters());
        view.put("hasPassword", account.getEncryptedPassword() != null && !account.getEncryptedPassword().isBlank());
        view.put("lastVerifiedAt", account.getLastVerifiedAt());
        view.put("lastResult", account.getLastResult());
        view.put("lastError", account.getLastError());
        // 会员信息（V35）：页面直接展示缓存值，点「刷新会员」才实时查 UAA
        view.put("vipActive", account.getVipActive());
        view.put("vipExpireAt", account.getVipExpireAt());
        view.put("vipLevel", account.getVipLevel());
        view.put("vipRoleNames", account.getVipRoleNames());
        view.put("vipCheckedAt", account.getVipCheckedAt());
        // 需求 3.1 注：478 图形验证——页面「图形验证」列据此提示待提交。
        view.put("captchaRequired", Boolean.TRUE.equals(account.getCaptchaRequired()));
        view.put("captchaRequiredAt", account.getCaptchaRequiredAt());
        view.put("captchaVerifiedAt", account.getCaptchaVerifiedAt());
        // 账户是否会员：页面「账户类型」列直接显示，双池调度靠它。
        view.put("member", isMemberAccount(account));
        putQuotaFields(view, account);
        view.put("createdAt", account.getCreatedAt());
        view.put("updatedAt", account.getUpdatedAt());
        return view;
    }

    private void putQuotaFields(Map<String, Object> view, CrawlerSiteAccount account) {
        view.put("dailyChapterLimit", account.getDailyChapterLimit());
        view.put("todayUsed", quotaService.todayUsed(account));
        view.put("todayRemaining", quotaService.todayRemaining(account));
        view.put("dailyUsageDate", account.getDailyUsageDate());
    }

    private Map<String, Object> domainMap(String siteCode) {
        List<CrawlerSiteDomain> api = sorted(domainRepository.findBySiteCodeAndPurposeAndEnabledTrueOrderByKindAscPriorityAscIdAsc(
                siteCode, CrawlerSiteDomain.Purpose.API));
        List<CrawlerSiteDomain> web = sorted(domainRepository.findBySiteCodeAndPurposeAndEnabledTrueOrderByKindAscPriorityAscIdAsc(
                siteCode, CrawlerSiteDomain.Purpose.WEB));
        Map<String, Object> domains = new LinkedHashMap<>();
        domains.put("api", api.stream().map(this::domainView).toList());
        domains.put("web", web.stream().map(this::domainView).toList());
        return domains;
    }

    private List<CrawlerSiteDomain> sorted(List<CrawlerSiteDomain> domains) {
        return domains.stream()
                .sorted(Comparator
                        .comparingInt((CrawlerSiteDomain d) -> d.getKind() == CrawlerSiteDomain.Kind.PRIMARY ? 0 : 1)
                        .thenComparing(d -> d.getPriority() == null ? 100 : d.getPriority())
                        .thenComparing(d -> d.getId() == null ? 0L : d.getId()))
                .toList();
    }

    private Map<String, Object> domainView(CrawlerSiteDomain domain) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("url", domain.getUrl());
        view.put("kind", domain.getKind().name());
        view.put("priority", domain.getPriority());
        return view;
    }

    private Map<String, Object> configMap(String adapter) {
        CrawlerSiteTypeConfig config = typeConfigRepository.findById(adapter)
                .orElseGet(() -> CrawlerSiteTypeConfig.builder().adapter(adapter).build());
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("failureThreshold", config.getFailureThreshold());
        map.put("cooldownMinutes", config.getCooldownMinutes());
        map.put("quotaCooldownMinutes", config.getQuotaCooldownMinutes());
        return map;
    }

    private void requireUaaSite(CrawlerSite site) {
        if (!"uaa".equals(site.getAdapter())) {
            throw new BusinessException("只有 UAA 站点支持账号配置: " + site.getCode());
        }
    }

    private String normalizeSiteCode(String siteCode) {
        return siteCode == null ? "" : siteCode.trim().toLowerCase();
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String text = value.trim();
        return text.isEmpty() ? null : text;
    }
}
