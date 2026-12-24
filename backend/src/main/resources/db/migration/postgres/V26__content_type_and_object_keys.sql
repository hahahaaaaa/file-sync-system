-- V26: 内容类型（漫画）与图片 object key 过渡列（D10 / D11 / D13）。
-- 只新增可空列 / 带默认值列，不删除任何原始正文列。
-- 任务类型枚举保持 CRAWL_LIST / CRAWL_DETAIL / EXPORT 不变，漫画用 content_type 区分。
--
-- rollback: ALTER TABLE novel_article DROP COLUMN IF EXISTS content_type, DROP COLUMN IF EXISTS cover_object_key;

ALTER TABLE novel_article
    ADD COLUMN IF NOT EXISTS content_type VARCHAR(16) DEFAULT 'novel',
    ADD COLUMN IF NOT EXISTS cover_object_key VARCHAR(512);

ALTER TABLE novel_chapter
    ADD COLUMN IF NOT EXISTS content_type VARCHAR(16) DEFAULT 'novel',
    ADD COLUMN IF NOT EXISTS image_object_keys TEXT,
    ADD COLUMN IF NOT EXISTS comic_chapter_id VARCHAR(64);

ALTER TABLE novel_content_segment
    ADD COLUMN IF NOT EXISTS image_object_keys TEXT;

ALTER TABLE novel_online_shelf
    ADD COLUMN IF NOT EXISTS cover_object_key VARCHAR(512);

ALTER TABLE crawler_task
    ADD COLUMN IF NOT EXISTS content_type VARCHAR(16) DEFAULT 'novel',
    ADD COLUMN IF NOT EXISTS task_source VARCHAR(24);

CREATE INDEX IF NOT EXISTS idx_novel_article_content_type ON novel_article (content_type);
