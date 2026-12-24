-- V39: UAA 站点账户的 478 待人工处理标记（需求 3.1 注，2026-12-02 改为纯人工）。
--
-- 背景：UAA 的 478 只有提交图形验证码后才可能解除，而验证码必须在该账户登录态下手动提交。
-- 系统不再自动取图/提交，改为：撞 478 → 置 captcha_required=true → worker 停止调度该账户
-- → 页面展示账号密码供人手动处理 → 人工处理完点「恢复调度」清标记。
--
-- captcha_required   true/nil：是否因 478 停止调度（nil 视为 false，兼容存量大户）
-- captcha_required_at 最近一次撞 478 的时间
-- captcha_verified_at 最近一次人工恢复调度的时间
--
-- rollback: ALTER TABLE crawler_site_account
--             DROP COLUMN IF EXISTS captcha_required,
--             DROP COLUMN IF EXISTS captcha_required_at,
--             DROP COLUMN IF EXISTS captcha_verified_at;

ALTER TABLE crawler_site_account ADD COLUMN IF NOT EXISTS captcha_required    boolean NULL;
ALTER TABLE crawler_site_account ADD COLUMN IF NOT EXISTS captcha_required_at timestamp NULL;
ALTER TABLE crawler_site_account ADD COLUMN IF NOT EXISTS captcha_verified_at timestamp NULL;

COMMENT ON COLUMN crawler_site_account.captcha_required IS '撞 478 后待人工提交图形验证码：true 时 worker 停止调度该账户（V39）';
COMMENT ON COLUMN crawler_site_account.captcha_required_at IS '最近一次撞 478 的时间（V39）';
COMMENT ON COLUMN crawler_site_account.captcha_verified_at IS '最近一次人工恢复调度的时间（V39）';
