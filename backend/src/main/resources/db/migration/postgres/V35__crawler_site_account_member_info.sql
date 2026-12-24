-- V35: UAA 站点账户的会员信息缓存（会员有效期，见 report.md §14.8）。
-- 会员到期时间在 user/info 的 authTime（UTC），不是 vipTime；
-- vipActive 直接采信 isVip，页面用 vipExpireAt + vipActive 展示「会员至 yyyy-MM-dd / 已过期」。
--
-- rollback: ALTER TABLE crawler_site_account
--             DROP COLUMN vip_active, DROP COLUMN vip_expire_at,
--             DROP COLUMN vip_level, DROP COLUMN vip_role_names, DROP COLUMN vip_checked_at;

ALTER TABLE crawler_site_account ADD COLUMN IF NOT EXISTS vip_active       boolean NULL;
ALTER TABLE crawler_site_account ADD COLUMN IF NOT EXISTS vip_expire_at    timestamp NULL;
ALTER TABLE crawler_site_account ADD COLUMN IF NOT EXISTS vip_level        integer NULL;
ALTER TABLE crawler_site_account ADD COLUMN IF NOT EXISTS vip_role_names   varchar(128) NULL;
ALTER TABLE crawler_site_account ADD COLUMN IF NOT EXISTS vip_checked_at   timestamp NULL;

COMMENT ON COLUMN crawler_site_account.vip_active IS 'UAA isVip：当前是否会员（V35）';
COMMENT ON COLUMN crawler_site_account.vip_expire_at IS 'UAA authTime：会员到期时间，已换算本地时区（V35）';
COMMENT ON COLUMN crawler_site_account.vip_level IS 'UAA vipLevel：仅展示，勿当套餐档位（V35）';
COMMENT ON COLUMN crawler_site_account.vip_role_names IS 'UAA roleNames：身份名，如 VIP会员（V35）';
COMMENT ON COLUMN crawler_site_account.vip_checked_at IS '会员信息最近查询时间（V35）';
