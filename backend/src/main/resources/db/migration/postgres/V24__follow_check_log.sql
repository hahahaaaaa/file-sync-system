-- V24: 追更检查日志（静默入库，仅任务 / 日志可查）。done_source_ids 支持断点续抓。
--
-- rollback: DROP TABLE IF EXISTS follow_check_log;

CREATE TABLE IF NOT EXISTS follow_check_log (
    id               BIGSERIAL PRIMARY KEY,
    subscription_id  BIGINT NOT NULL,
    batch_id         VARCHAR(64),
    catalog_hash     VARCHAR(128),
    new_item_count   INTEGER NOT NULL DEFAULT 0,
    saved_count      INTEGER NOT NULL DEFAULT 0,
    status           VARCHAR(24) NOT NULL,
    failure_reason   VARCHAR(1024),
    done_source_ids  TEXT,
    check_started_at TIMESTAMP,
    check_finished_at TIMESTAMP,
    created_at       TIMESTAMP DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_follow_log_sub_started
    ON follow_check_log (subscription_id, check_started_at);
