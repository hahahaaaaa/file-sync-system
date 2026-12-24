-- V23: 作品级追更标记（仅已入库作品，小说 + 漫画）。对应 PRD 需求 5 / 决策 D16~D18。
-- article_id 唯一：一部作品一条监听；不建物理外键，与 novel_article.id 逻辑关联。
--
-- rollback: DROP TABLE IF EXISTS follow_subscription;

CREATE TABLE IF NOT EXISTS follow_subscription (
    id                    BIGSERIAL PRIMARY KEY,
    article_id            BIGINT NOT NULL,
    content_type          VARCHAR(16) NOT NULL DEFAULT 'novel',
    enabled               BOOLEAN NOT NULL DEFAULT TRUE,
    paused                BOOLEAN NOT NULL DEFAULT FALSE,
    cron_override         VARCHAR(64),
    last_checked_at       TIMESTAMP,
    last_catalog_hash     VARCHAR(128),
    last_cursor_source_id VARCHAR(128),
    last_updated_at       TIMESTAMP,
    last_failure_reason   VARCHAR(1024),
    retry_count           INTEGER NOT NULL DEFAULT 0,
    created_at            TIMESTAMP DEFAULT now(),
    updated_at            TIMESTAMP DEFAULT now(),
    CONSTRAINT uk_follow_subscription_article UNIQUE (article_id)
);

CREATE INDEX IF NOT EXISTS idx_follow_enabled_paused
    ON follow_subscription (enabled, paused);
