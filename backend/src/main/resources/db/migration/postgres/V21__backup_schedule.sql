-- V21: 备份周期配置（单例行，id=1）。对应 PRD 需求 1.2 / 决策 D3、D6、D7。
-- 语义：默认关闭需手动启用；四档周期（DAILY/WEEKLY/MONTHLY/CRON），默认每天 03:00；
-- 远端前缀默认 reader-backups、默认不按账户 / 日期分目录；保留最近 N 份（默认 10）。
-- 不修改已执行脚本，避免 Flyway checksum 不一致。
--
-- rollback: DROP TABLE IF EXISTS backup_schedule_config;

CREATE TABLE IF NOT EXISTS backup_schedule_config (
    id                      BIGINT PRIMARY KEY,
    enabled                 BOOLEAN NOT NULL DEFAULT FALSE,
    schedule_type           VARCHAR(16) NOT NULL DEFAULT 'DAILY',
    cron_expression         VARCHAR(64) NOT NULL DEFAULT '0 0 3 * * ?',
    account_ref             VARCHAR(128),
    provider                VARCHAR(32),
    source                  VARCHAR(24),
    prefix                  VARCHAR(255) NOT NULL DEFAULT 'reader-backups',
    account_segment_enabled BOOLEAN NOT NULL DEFAULT FALSE,
    date_segment_enabled    BOOLEAN NOT NULL DEFAULT FALSE,
    retention_count         INTEGER NOT NULL DEFAULT 10,
    retry_max               INTEGER NOT NULL DEFAULT 3,
    retry_backoff_base_ms   INTEGER NOT NULL DEFAULT 2000,
    last_run_at             TIMESTAMP,
    last_result             VARCHAR(16),
    last_failure_reason     VARCHAR(1024),
    last_package_size       BIGINT,
    created_at              TIMESTAMP DEFAULT now(),
    updated_at              TIMESTAMP DEFAULT now()
);

INSERT INTO backup_schedule_config (id)
SELECT 1 WHERE NOT EXISTS (SELECT 1 FROM backup_schedule_config WHERE id = 1);
