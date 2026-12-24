-- V25: 追更全局配置（单例行，id=1）。重试 / 退避 / 并发 / 超限行为全部页面可配（D21 / D24）。
-- 默认串行（concurrency_limit=1）、默认 60 分钟检查一次、默认超限跳过本轮。
--
-- rollback: DROP TABLE IF EXISTS follow_global_config;

CREATE TABLE IF NOT EXISTS follow_global_config (
    id                           BIGINT PRIMARY KEY,
    default_cron                 VARCHAR(64) NOT NULL DEFAULT '0 0/60 * * * ?',
    batch_max_duration_minutes   INTEGER NOT NULL DEFAULT 30,
    max_wait_minutes             INTEGER NOT NULL DEFAULT 45,
    retry_max                    INTEGER NOT NULL DEFAULT 3,
    retry_backoff_seconds        VARCHAR(64) NOT NULL DEFAULT '30,120,600',
    concurrency_limit            INTEGER NOT NULL DEFAULT 1,
    over_limit_action            VARCHAR(24) NOT NULL DEFAULT 'SKIP_THIS_ROUND',
    single_check_timeout_seconds INTEGER NOT NULL DEFAULT 120,
    updated_at                   TIMESTAMP DEFAULT now()
);

INSERT INTO follow_global_config (id)
SELECT 1 WHERE NOT EXISTS (SELECT 1 FROM follow_global_config WHERE id = 1);
