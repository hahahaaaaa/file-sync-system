-- V5: UAA 在线阅读按需入库（LAZY 模式）
-- 见 md/UAA在线阅读按需入库方案.md §3.2

ALTER TABLE novel_article ADD COLUMN fetch_mode         varchar(16) NOT NULL DEFAULT 'CRAWL';
ALTER TABLE novel_article ADD COLUMN catalog_fetched_at timestamp;
ALTER TABLE novel_chapter ADD COLUMN content_state      varchar(16) NOT NULL DEFAULT 'READY';

-- 存量：正文为空的章节视为待补；有分段正文（>2MB 章节）的不动
UPDATE novel_chapter c SET content_state = 'PENDING'
 WHERE (c.content_text IS NULL OR c.content_text = '')
   AND NOT EXISTS (SELECT 1 FROM novel_content_segment s WHERE s.chapter_id = c.id);

CREATE INDEX idx_article_fetch_mode_site ON novel_article (fetch_mode, site_code);
CREATE INDEX idx_chapter_state           ON novel_chapter (article_id, content_state);
