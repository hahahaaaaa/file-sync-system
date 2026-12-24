-- V39 rollback: 移除 UAA 站点账户的 478 待人工处理标记。
-- 回滚后 worker 仍会读 captchaRequired 字段，但后端不再写入；账号不会被 478 自动停调度。

ALTER TABLE crawler_site_account DROP COLUMN IF EXISTS captcha_verified_at;
ALTER TABLE crawler_site_account DROP COLUMN IF EXISTS captcha_required_at;
ALTER TABLE crawler_site_account DROP COLUMN IF EXISTS captcha_required;
