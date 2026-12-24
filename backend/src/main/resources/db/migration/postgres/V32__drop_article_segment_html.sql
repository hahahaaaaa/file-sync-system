-- V32: 整本正文 / 分段正文也不再保存 HTML / Markdown，只保留 content_text。
-- 与 V31（novel_chapter）保持一致：PG 只存文本 + image_object_keys（图片走 silo 或外链）。
--
-- 影响：novel_article.content_html / content_markdown（整本 HTML，供无章节书与重解析）
--       以及 novel_content_segment 的同名列全部删除；阅读器按 content_text 渲染。
-- rollback: ALTER TABLE novel_article ADD COLUMN content_html TEXT, ADD COLUMN content_markdown TEXT;
--           ALTER TABLE novel_content_segment ADD COLUMN content_html TEXT, ADD COLUMN content_markdown TEXT;
--           （内容不可恢复，只能重新采集或从备份还原）

ALTER TABLE novel_article
    DROP COLUMN IF EXISTS content_html,
    DROP COLUMN IF EXISTS content_markdown;

ALTER TABLE novel_content_segment
    DROP COLUMN IF EXISTS content_html,
    DROP COLUMN IF EXISTS content_markdown;
