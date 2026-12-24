-- V5 回滚：UAA 在线阅读按需入库
DROP INDEX IF EXISTS idx_chapter_state;
DROP INDEX IF EXISTS idx_article_fetch_mode_site;

ALTER TABLE novel_chapter DROP COLUMN content_state;
ALTER TABLE novel_article DROP COLUMN catalog_fetched_at;
ALTER TABLE novel_article DROP COLUMN fetch_mode;
