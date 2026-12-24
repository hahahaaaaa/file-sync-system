-- V27: 额度实时化（D23）。crawler_quota_usage_log 记录每章增量流水；
-- crawler_site_account.quota_config_version 每次配置变更自增，用于绕过运行时快照。
-- 不改变每日 0:05 重置口径与 478 判定语义。
--
-- rollback: DROP TABLE IF EXISTS crawler_quota_usage_log;
-- rollback: ALTER TABLE crawler_site_account DROP COLUMN IF EXISTS quota_config_version;

CREATE TABLE IF NOT EXISTS crawler_quota_usage_log (
    id           BIGSERIAL PRIMARY KEY,
    site_code    VARCHAR(32) NOT NULL,
    account_id   BIGINT,
    task_id      BIGINT,
    task_source  VARCHAR(24),
    content_type VARCHAR(16),
    delta        INTEGER NOT NULL DEFAULT 0,
    used_after   INTEGER,
    occurred_at  TIMESTAMP DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_quota_usage_site_time
    ON crawler_quota_usage_log (site_code, occurred_at);

ALTER TABLE crawler_site_account
    ADD COLUMN IF NOT EXISTS quota_config_version BIGINT DEFAULT 0;
