-- V31: 章节不再保存正文 HTML / Markdown，只保留 content_text（阅读器按文本 + image_object_keys 渲染）。
-- 背景：图片与封面已迁到 silo（object key），章节 HTML 只剩排版信息且占 2.3GB；
-- 产品决定「新增章节也不保留 content_html / content_markdown」。
--
-- 注意：novel_article / novel_content_segment 的同名列不动（整本 HTML、分段正文仍是另一套口径）。
-- rollback: ALTER TABLE novel_chapter ADD COLUMN content_html TEXT, ADD COLUMN content_markdown TEXT;
--           （内容无法恢复，只能从备份或重新采集获得）

ALTER TABLE novel_chapter
    DROP COLUMN IF EXISTS content_html,
    DROP COLUMN IF EXISTS content_markdown;
