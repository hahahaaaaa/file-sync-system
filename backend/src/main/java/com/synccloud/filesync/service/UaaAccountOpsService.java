package com.synccloud.filesync.service;

import com.synccloud.filesync.client.UaaReadWorkerClient;
import com.synccloud.filesync.entity.CrawlerSite;
import com.synccloud.filesync.entity.CrawlerSiteAccount;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.CrawlerSiteAccountRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * UAA 站点的「账号运维」：478 待人工处理（需求 3.1 注）与修改登录密码（需求 3.3）。
 *
 * <p><b>478 处理口径（2026-12-02 调整）</b>：图形验证码必须由人手动登录 UAA 提交，
 * 系统<b>不自动取图、不自动提交</b>。原因见 report-register-flow.md §13.3 / §16.4 / §17：
 * 「提交验证码 → 立即恢复」的闭环**从未验证成功**，作者明确写「解除条件未确认」
 * 「冷却窗口不稳定」，能确定的只有一点——<b>只有提交了验证码之后，478 才可能解除</b>，
 * 服务端何时放行不可控。
 *
 * <p>因此本系统的职责收缩为三件事：
 * <ol>
 *   <li>触发 478 → 标记该账户「待人工处理」，worker 立刻停止调度这个账号；</li>
 *   <li>页面把该账户的<b>登录名与密码明文</b>显示出来，供人手动登录 UAA 提交验证码；</li>
 *   <li>人工处理完点「已处理」→ 清标记，账户重新参与调度。</li>
 * </ol>
 *
 * <p>改密仍委托 worker（它持有登录态与站点代理）；后端只做参数校验与密码落库。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UaaAccountOpsService {
    /** UAA 侧密码长度硬约束（注册与改密一致）。 */
    public static final int MIN_PASSWORD_LENGTH = 6;
    public static final int MAX_PASSWORD_LENGTH = 18;

    private final CrawlerSiteAccountRepository accountRepository;
    private final CrawlerSiteAccountService accountService;
    private final CrawlerSecretService secretService;
    private final UaaReadWorkerClient workerClient;

    /**
     * 取该账户的登录凭据，供人手动登录 UAA 提交图形验证码。
     * <p>
     * 只有「待人工处理」的账户才返回明文密码：这是 478 刚性约束下唯一可行的补救手段
     * （UAA 的验证码必须在该账号的登录态下提交）。其余状态下只返回登录名，避免密码被随手查看。
     */
    public Map<String, Object> loginCredential(Long accountId) {
        CrawlerSiteAccount account = requireUaaAccount(accountId);
        boolean pending = Boolean.TRUE.equals(account.getCaptchaRequired());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("accountId", account.getId());
        result.put("label", account.getLabel());
        result.put("loginName", account.getLoginName());
        result.put("captchaRequired", pending);
        result.put("captchaRequiredAt", account.getCaptchaRequiredAt());
        // 只在待人工处理时给密码：页面拿到后可一键复制，去 UAA 手动登录提交验证码。
        result.put("password", pending ? secretService.decrypt(account.getEncryptedPassword()) : null);
        if (pending) {
            result.put("note", "该账户已因 478 停止调度。请用上面的账号密码手动登录 UAA 提交图形验证码，"
                    + "处理完成后点「恢复调度」。478 只有提交验证码后才可能解除，何时放行由 UAA 决定。");
        }
        return result;
    }

    /**
     * 人工处理完 478 后恢复调度：清掉「待人工处理」标记，账户重新参与采集。
     * 系统不校验 UAA 是否真的放行——那是服务端的事，这里只认人的判断。
     */
    @Transactional
    public Map<String, Object> resume(Long accountId) {
        CrawlerSiteAccount account = requireUaaAccount(accountId);
        boolean wasPending = Boolean.TRUE.equals(account.getCaptchaRequired());
        account.setCaptchaRequired(Boolean.FALSE);
        account.setCaptchaRequiredAt(null);
        account.setCaptchaVerifiedAt(LocalDateTime.now());
        account.setLastErrorCode(null);
        account.setLastError(null);
        if (account.getStatus() == CrawlerSiteAccount.Status.COOLING) {
            account.setStatus(CrawlerSiteAccount.Status.ACTIVE);
            account.setCooldownUntil(null);
            account.setFailureCount(0);
        }
        CrawlerSiteAccount saved = accountRepository.save(account);
        log.info("UAA 账户已人工恢复调度 accountId={} label={} wasPending={}",
                saved.getId(), saved.getLabel(), wasPending);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("accountId", saved.getId());
        result.put("captchaRequired", false);
        result.put("captchaVerifiedAt", saved.getCaptchaVerifiedAt());
        result.put("note", "已恢复调度。若 UAA 仍返回 478，账户会再次进入「待人工处理」。");
        return result;
    }

    /**
     * 修改账户登录密码。
     * <p>
     * UAA 侧不校验旧密码，但这里仍要求用户填写「当前密码」：一是 worker 需要它先登录拿 token，
     * 二是避免误操作把账户改到一个打不开的密码上。新密码写回 crawler_site_account，
     * 后续采集/阅读都用新密码登录。
     */
    @Transactional
    public Map<String, Object> changePassword(Long accountId, String oldPassword, String newPassword) {
        CrawlerSiteAccount account = requireUaaAccount(accountId);
        validatePassword(newPassword);
        String current = oldPassword == null || oldPassword.isBlank()
                ? secretService.decrypt(account.getEncryptedPassword())
                : oldPassword;
        if (current == null || current.isBlank()) {
            throw new BusinessException("账户库里没有可用密码，请先填写当前密码");
        }
        Map<String, Object> raw = workerClient.changePassword(accountId, current, newPassword);
        account.setEncryptedPassword(secretService.encrypt(newPassword));
        // 改密后旧的登录态可能仍有效（UAA 不吊销 token），但密码已变：清掉错误标记，让账号可用。
        account.setLastErrorCode(null);
        account.setLastError(null);
        if (account.getStatus() == CrawlerSiteAccount.Status.COOLING) {
            account.setStatus(CrawlerSiteAccount.Status.ACTIVE);
            account.setCooldownUntil(null);
            account.setFailureCount(0);
        }
        accountRepository.save(account);
        log.info("UAA 账户密码已修改 accountId={} label={} worker={}", account.getId(), account.getLabel(), raw.get("ok"));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("accountId", account.getId());
        result.put("label", account.getLabel());
        result.put("passwordUpdatedAt", LocalDateTime.now());
        return result;
    }

    /** 人工「重置」账户时一并清掉待验证标记：重置语义就是让这个号重新参与采集。 */
    @Transactional
    public void clearCaptchaFlag(CrawlerSiteAccount account) {
        if (account == null) {
            return;
        }
        account.setCaptchaRequired(Boolean.FALSE);
        account.setCaptchaRequiredAt(null);
    }

    private CrawlerSiteAccount requireUaaAccount(Long accountId) {
        if (accountId == null) {
            throw new BusinessException("账户 id 不能为空");
        }
        CrawlerSiteAccount account = accountService.require(accountId);
        CrawlerSite site = accountService.requireSite(account.getSiteCode());
        if (!"uaa".equals(site.getAdapter())) {
            throw new BusinessException("只有 UAA 站点账户支持该操作: " + account.getSiteCode());
        }
        return account;
    }

    private void validatePassword(String password) {
        if (password == null || password.isEmpty()) {
            throw new BusinessException("新密码不能为空");
        }
        int length = password.codePointCount(0, password.length());
        if (length < MIN_PASSWORD_LENGTH || length > MAX_PASSWORD_LENGTH) {
            throw new BusinessException("新密码长度须在 " + MIN_PASSWORD_LENGTH + "-" + MAX_PASSWORD_LENGTH + " 位之间");
        }
    }
}
