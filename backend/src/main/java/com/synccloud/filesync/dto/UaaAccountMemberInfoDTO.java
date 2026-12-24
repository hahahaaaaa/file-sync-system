package com.synccloud.filesync.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * UAA 站点账户的会员信息（report.md §14.8：会员有效期在 user/info 的 authTime）。
 * <p>
 * {@code authTime} 是 UAA 原样返回的 UTC 时间串（如 2026-12-07T00:00:00.000+00:00），
 * {@code authTimeFormat} 是它的显示值，{@code vipExpireAt} 是后端换算成本地时区后的时间，
 * 页面统一用 {@code vipExpireAt} 展示、用 {@code vipActive} 判断是否仍在有效期。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UaaAccountMemberInfoDTO {
    private Long accountId;
    private String siteCode;
    private String label;
    private String loginName;
    /** UAA 账号 id，用于核对查的是哪个号。 */
    private String userId;
    private String nickName;
    /** 当前是否会员（UAA 的 isVip，直接采信）。 */
    private Boolean vipActive;
    /** 会员到期时间（UTC 原始值）。 */
    private String authTime;
    /** UAA 给出的显示值（yyyy-MM-dd HH:mm:ss）。 */
    private String authTimeFormat;
    /** 会员到期时间（本地时区），页面展示用。 */
    private LocalDateTime vipExpireAt;
    private String roleNames;
    private Integer vipLevel;
    private Integer nobleLevel;
    private String nobleTime;
    /** 付费会员的收藏上限加成。 */
    private Integer extraCollectCount;
    /** 本次查询时间；null 表示是库里缓存的历史值。 */
    private LocalDateTime checkedAt;
    /** true 表示没有打 UAA，返回的是上次查询结果。 */
    private Boolean cached;
}
