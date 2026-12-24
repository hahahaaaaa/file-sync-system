-- V22: 备份执行记录（手动 / 周期共用），用于页面展示最近执行时间、结果、包体大小与失败原因。
--
-- rollback: DROP TABLE IF EXISTS backup_record;

CREATE TABLE IF NOT EXISTS backup_record (
    id              BIGSERIAL PRIMARY KEY,
    account_ref     VARCHAR(128),
    provider        VARCHAR(32),
    remote_key      VARCHAR(1024),
    size_bytes      BIGINT,
    content_hash    VARCHAR(128),
    package_version INTEGER,
    category        VARCHAR(32),
    trigger_type    VARCHAR(16) NOT NULL DEFAULT 'MANUAL',
    status          VARCHAR(16) NOT NULL,
    error_message   VARCHAR(1024),
    created_at      TIMESTAMP DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_backup_record_account_created
    ON backup_record (account_ref, created_at);
