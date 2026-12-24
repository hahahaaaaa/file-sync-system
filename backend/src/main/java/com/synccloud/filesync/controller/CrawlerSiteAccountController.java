package com.synccloud.filesync.controller;

import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.dto.CrawlerSiteAccountRequest;
import com.synccloud.filesync.dto.UaaAccountMemberInfoDTO;
import com.synccloud.filesync.exception.UaaReadException;
import com.synccloud.filesync.service.CrawlerSiteAccountDailyQuotaService;
import com.synccloud.filesync.service.CrawlerSiteAccountService;
import com.synccloud.filesync.service.UaaAccountMemberInfoService;
import com.synccloud.filesync.service.UaaAccountOpsService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/crawler")
@RequiredArgsConstructor
public class CrawlerSiteAccountController {
    private final CrawlerSiteAccountService service;
    private final CrawlerSiteAccountDailyQuotaService quotaService;
    private final UaaAccountMemberInfoService memberInfoService;
    private final UaaAccountOpsService accountOpsService;

    @GetMapping("/site-accounts")
    public ApiResponse<List<Map<String, Object>>> list(@RequestParam(required = false) String siteCode,
                                                       @RequestParam(required = false) String status,
                                                       @RequestParam(required = false) Boolean memberChapters) {
        return ApiResponse.success(service.list(siteCode, status, memberChapters));
    }

    /** 会员剩余额度汇总（需求 #7）：任务页卡片主指标。 */
    @GetMapping("/quota/summary")
    public ApiResponse<Map<String, Object>> quotaSummary(@RequestParam(required = false) String siteCode) {
        return ApiResponse.success(service.quotaSummary(siteCode));
    }

    @PostMapping("/site-accounts")
    public ApiResponse<Map<String, Object>> create(@RequestBody CrawlerSiteAccountRequest request) {
        try {
            return ApiResponse.success(service.create(request));
        } catch (Exception e) {
            return ApiResponse.error("保存站点账户失败: " + e.getMessage());
        }
    }

    @PutMapping("/site-accounts/{id}")
    public ApiResponse<Map<String, Object>> update(@PathVariable Long id,
                                                   @RequestBody CrawlerSiteAccountRequest request) {
        try {
            return ApiResponse.success(service.update(id, request));
        } catch (Exception e) {
            return ApiResponse.error("保存站点账户失败: " + e.getMessage());
        }
    }

    @DeleteMapping("/site-accounts/{id}")
    public ApiResponse<Void> delete(@PathVariable Long id) {
        service.delete(id);
        return ApiResponse.success(null);
    }

    @PostMapping("/site-accounts/{id}/reset")
    public ApiResponse<Map<String, Object>> reset(@PathVariable Long id) {
        return ApiResponse.success(service.reset(id));
    }

    /** 重置该账户「今日已用章节数」。 */
    @PostMapping("/site-accounts/{id}/daily-usage/reset")
    public ApiResponse<Map<String, Object>> resetDailyUsage(@PathVariable Long id) {
        try {
            quotaService.resetToday(id);
            return ApiResponse.success(service.get(id));
        } catch (Exception e) {
            return ApiResponse.error("重置今日用量失败: " + e.getMessage());
        }
    }

    /** 会员信息（会员有效期）缓存值：不打 UAA，页面首次渲染用。 */
    @GetMapping("/site-accounts/{id}/member-info")
    public ApiResponse<UaaAccountMemberInfoDTO> memberInfo(@PathVariable Long id) {
        try {
            return ApiResponse.success(memberInfoService.cached(id));
        } catch (Exception e) {
            return ApiResponse.error("读取会员信息失败: " + e.getMessage());
        }
    }

    /** 实时查询会员信息（需要 worker 用该账户登录 UAA），查询结果回写缓存。 */
    @PostMapping("/site-accounts/{id}/member-info/refresh")
    public ApiResponse<UaaAccountMemberInfoDTO> refreshMemberInfo(@PathVariable Long id) {
        try {
            return ApiResponse.success(memberInfoService.refresh(id));
        } catch (UaaReadException e) {
            return ApiResponse.error(e.getMessage(), e.getErrorCode());
        } catch (Exception e) {
            return ApiResponse.error("查询会员信息失败: " + e.getMessage());
        }
    }

    // -------------------------- 需求 3.1 注（478 待人工处理）/ 3.3（改密）

    /**
     * 478 待人工处理的账户凭据：返回登录名，**待处理状态下额外返回密码明文**，
     * 供人手动登录 UAA 提交图形验证码（系统不自动提交，见 UaaAccountOpsService 类注释）。
     */
    @GetMapping("/site-accounts/{id}/login-credential")
    public ApiResponse<Map<String, Object>> loginCredential(@PathVariable Long id) {
        try {
            return ApiResponse.success(accountOpsService.loginCredential(id));
        } catch (Exception e) {
            return ApiResponse.error("读取账户凭据失败: " + e.getMessage());
        }
    }

    /** 人工处理完 478 后恢复调度：清掉待人工处理标记，账户重新参与采集。 */
    @PostMapping("/site-accounts/{id}/resume")
    public ApiResponse<Map<String, Object>> resume(@PathVariable Long id) {
        try {
            return ApiResponse.success(accountOpsService.resume(id));
        } catch (Exception e) {
            return ApiResponse.error("恢复调度失败: " + e.getMessage());
        }
    }

    /** 需求 3.3：修改账户登录密码（新密码 6–18 位，UAA 不校验旧密码）。 */
    @PostMapping("/site-accounts/{id}/password")
    public ApiResponse<Map<String, Object>> changePassword(@PathVariable Long id,
                                                           @RequestBody Map<String, Object> body) {
        try {
            return ApiResponse.success(accountOpsService.changePassword(
                    id,
                    body.get("oldPassword") == null ? null : String.valueOf(body.get("oldPassword")),
                    body.get("newPassword") == null ? null : String.valueOf(body.get("newPassword"))));
        } catch (UaaReadException e) {
            return ApiResponse.error(e.getMessage(), e.getErrorCode());
        } catch (Exception e) {
            return ApiResponse.error("修改密码失败: " + e.getMessage());
        }
    }

    @GetMapping("/internal/site-accounts/{siteCode}")
    public ApiResponse<Map<String, Object>> internal(@PathVariable String siteCode,
                                                     @RequestParam(required = false) Boolean memberChapters,
                                                     @RequestParam(required = false) Long readAccountId) {
        try {
            return ApiResponse.success(service.internal(siteCode, memberChapters, readAccountId));
        } catch (Exception e) {
            return ApiResponse.error("读取站点账户失败: " + e.getMessage());
        }
    }
}
