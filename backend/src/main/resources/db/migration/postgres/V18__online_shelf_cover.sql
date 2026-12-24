-- V18: 在线书架自包含封面（加入书架即落库）。
-- 语义：加入书架 = 建 novel_article + 落库封面，书架与书库通过 article_id 关联。
-- 封面由后端委托 worker 按书源 rule 站点代理下载后全量写入，不设大小上限；
-- novel_article.cover_base64 保留同一份数据，两处写入互不依赖，书架可独立展示封面。
-- 不修改已执行的 V12/V17，避免 Flyway checksum 不一致。
--
-- rollback: ALTER TABLE novel_online_shelf
--   DROP COLUMN IF EXISTS cover_hash, DROP COLUMN IF EXISTS cover_size_bytes,
--   DROP COLUMN IF EXISTS cover_mime_type, DROP COLUMN IF EXISTS cover_base64;

ALTER TABLE novel_online_shelf
    ADD COLUMN IF NOT EXISTS cover_base64 TEXT,
    ADD COLUMN IF NOT EXISTS cover_mime_type VARCHAR(32),
    ADD COLUMN IF NOT EXISTS cover_size_bytes BIGINT,
    ADD COLUMN IF NOT EXISTS cover_hash VARCHAR(128);
