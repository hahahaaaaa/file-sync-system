package com.synccloud.filesync.service;

import com.synccloud.filesync.client.UaaReadWorkerClient;
import com.synccloud.filesync.dto.UaaAccountMemberInfoDTO;
import com.synccloud.filesync.entity.CrawlerSiteAccount;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.CrawlerSiteAccountRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Map;

/**
 * UAA 站点账户的会员信息（会员有效期）查询与缓存。
 * <p>
 * 依据 report.md §14.8：会员到期时间在 {@code GET /console/app/user/info} 的 {@code authTime}
 * （UTC 零点，不是 vipTime），是否会员直接看 {@code isVip}。查询需要真实登录，
 * 因此每次查询结果都回写 {@code crawler_site_account}，页面默认展示缓存值，
 * 只有用户点「刷新会员」时才打 UAA。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UaaAccountMemberInfoService {
    /** 30 秒内刚查过的账户直接返回缓存，避免连点把账号打成风控。 */
    private static final long MIN_REFRESH_INTERVAL_SECONDS = 30;
    private static final DateTimeFormatter DISPLAY_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final CrawlerSiteAccountRepository accountRepository;
    private final UaaReadWorkerClient workerClient;

    /** 库里的缓存值，不发任何网络请求。 */
    @Transactional(readOnly = true)
    public UaaAccountMemberInfoDTO cached(Long accountId) {
        return toDto(require(accountId), true, null);
    }

    /** 实时查询会员信息并回写缓存。 */
    public UaaAccountMemberInfoDTO refresh(Long accountId) {
        CrawlerSiteAccount account = require(accountId);
        requireUaaAccount(account);
        LocalDateTime checkedAt = account.getVipCheckedAt();
        if (checkedAt != null && checkedAt.isAfter(LocalDateTime.now().minusSeconds(MIN_REFRESH_INTERVAL_SECONDS))) {
            return toDto(account, true, null);
        }
        Map<String, Object> raw = workerClient.userInfo(accountId);
        applyUserInfo(account, raw);
        CrawlerSiteAccount saved = accountRepository.save(account);
        log.info("UAA 会员信息已更新 accountId={} label={} vip={} expireAt={}",
                saved.getId(), saved.getLabel(), saved.getVipActive(), saved.getVipExpireAt());
        return toDto(saved, false, raw);
    }

    private void applyUserInfo(CrawlerSiteAccount account, Map<String, Object> raw) {
        LocalDateTime expireAt = parseAuthTime(stringValue(raw.get("authTime")), stringValue(raw.get("authTimeFormat")));
        Boolean vip = boolValue(raw.get("isVip"));
        if (vip == null && expireAt != null) {
            // isVip 缺失时按到期时间兜底，避免页面把有效会员显示成非会员。
            vip = expireAt.isAfter(LocalDateTime.now());
        }
        account.setVipActive(Boolean.TRUE.equals(vip));
        account.setVipExpireAt(expireAt);
        account.setVipLevel(intValue(raw.get("vipLevel")));
        String roleNames = stringValue(raw.get("roleNames"));
        account.setVipRoleNames(roleNames == null ? null : truncate(roleNames, 128));
        account.setVipCheckedAt(LocalDateTime.now());
    }

    /** authTime 是带时区的 ISO 串（UTC 零点）；解析失败时退回 authTimeFormat 的本地时间。 */
    private LocalDateTime parseAuthTime(String authTime, String authTimeFormat) {
        if (authTime != null && !authTime.isBlank()) {
            try {
                return OffsetDateTime.parse(authTime.trim())
                        .atZoneSameInstant(ZoneId.systemDefault())
                        .toLocalDateTime();
            } catch (DateTimeParseException ignored) {
                // 也见过不带时区的写法，继续按显示格式解析
            }
            LocalDateTime local = parseDisplay(authTime);
            if (local != null) {
                return local;
            }
        }
        return parseDisplay(authTimeFormat);
    }

    private LocalDateTime parseDisplay(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String text = value.trim();
        try {
            return LocalDateTime.parse(text, DISPLAY_FORMAT);
        } catch (DateTimeParseException ignored) {
            // 继续尝试 ISO / 纯日期
        }
        try {
            return LocalDateTime.parse(text, DateTimeFormatter.ISO_LOCAL_DATE_TIME);
        } catch (DateTimeParseException ignored) {
            // 只剩纯日期
        }
        try {
            return LocalDateTime.parse(text + "T00:00:00");
        } catch (DateTimeParseException ignored) {
            return null;
        }
    }

    /**
     * @param raw 本次查询的原始响应；为 null 表示只是读缓存（userId/nickName 等瞬时字段不落库，返回空）
     */
    private UaaAccountMemberInfoDTO toDto(CrawlerSiteAccount account, boolean cached, Map<String, Object> raw) {
        UaaAccountMemberInfoDTO.UaaAccountMemberInfoDTOBuilder builder = UaaAccountMemberInfoDTO.builder()
                .accountId(account.getId())
                .siteCode(account.getSiteCode())
                .label(account.getLabel())
                .loginName(account.getLoginName())
                .vipActive(account.getVipActive())
                .vipExpireAt(account.getVipExpireAt())
                .authTimeFormat(account.getVipExpireAt() == null ? null : account.getVipExpireAt().format(DISPLAY_FORMAT))
                .roleNames(account.getVipRoleNames())
                .vipLevel(account.getVipLevel())
                .checkedAt(account.getVipCheckedAt())
                .cached(cached);
        if (raw != null) {
            builder.authTime(stringValue(raw.get("authTime")))
                    .userId(stringValue(raw.get("userId")))
                    .nickName(stringValue(raw.get("nickName")))
                    .nobleLevel(intValue(raw.get("nobleLevel")))
                    .nobleTime(stringValue(raw.get("nobleTime")))
                    .extraCollectCount(intValue(raw.get("extraCollectCount")));
        }
        return builder.build();
    }

    private CrawlerSiteAccount require(Long accountId) {
        if (accountId == null) {
            throw new BusinessException("账户 id 不能为空");
        }
        return accountRepository.findById(accountId)
                .orElseThrow(() -> new BusinessException("站点账户不存在: " + accountId));
    }

    private void requireUaaAccount(CrawlerSiteAccount account) {
        if (!"uaa".equalsIgnoreCase(account.getSiteCode())) {
            throw new BusinessException("只有 UAA 站点账户支持查询会员信息: " + account.getSiteCode());
        }
        if (Boolean.FALSE.equals(account.getMemberChapters())) {
            throw new BusinessException("该账户是游客模式（不登录），没有会员信息");
        }
    }

    private static String stringValue(Object value) {
        if (value == null) {
            return null;
        }
        String text = String.valueOf(value).trim();
        return text.isEmpty() ? null : text;
    }

    private static Boolean boolValue(Object value) {
        if (value instanceof Boolean bool) {
            return bool;
        }
        if (value instanceof Number number) {
            return number.intValue() != 0;
        }
        String text = stringValue(value);
        if (text == null) {
            return null;
        }
        return "true".equalsIgnoreCase(text) || "1".equals(text) || "yes".equalsIgnoreCase(text);
    }

    private static Integer intValue(Object value) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        String text = stringValue(value);
        if (text == null) {
            return null;
        }
        try {
            return Integer.parseInt(text);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String truncate(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max);
    }
}
