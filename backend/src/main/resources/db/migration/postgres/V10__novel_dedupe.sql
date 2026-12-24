-- V10: 小说按书排重与按章合并（见 md/爬虫代理优先级与小说去重整改方案-2026-11-05.md §B3）
-- 书源引擎表 V9 由《小说多书源规则引擎与阅读改造方案》单独提供；本迁移不依赖 V9。

-- 1) 书的稳定身份 book_key（不做唯一约束，只做索引 + 业务判定）
ALTER TABLE novel_article ADD COLUMN IF NOT EXISTS book_key VARCHAR(256);
CREATE INDEX IF NOT EXISTS idx_novel_article_book_key ON novel_article (book_key);

-- 2) 章节展示顺序与源站章号
ALTER TABLE novel_chapter ADD COLUMN IF NOT EXISTS sequence_no INTEGER;
ALTER TABLE novel_chapter ADD COLUMN IF NOT EXISTS source_chapter_no INTEGER;

-- 3) 站点去重优先级（数值越小优先级越高）
ALTER TABLE crawler_site ADD COLUMN IF NOT EXISTS dedupe_priority INTEGER NOT NULL DEFAULT 100;
UPDATE crawler_site SET dedupe_priority = 10 WHERE code = 'uaa';
UPDATE crawler_site SET dedupe_priority = 20 WHERE code = 'sis001';
UPDATE crawler_site SET dedupe_priority = 30 WHERE code = 'pixiv';
UPDATE crawler_site SET dedupe_priority = 90 WHERE code = 'rule';

-- 4) 合并审计表（只记元数据，不含正文）
CREATE TABLE IF NOT EXISTS novel_merge_log (
    id BIGSERIAL PRIMARY KEY,
    book_key VARCHAR(256),
    canonical_id BIGINT NOT NULL,
    merged_id BIGINT NOT NULL,
    merged_site_code VARCHAR(32),
    merged_source_id VARCHAR(128),
    action VARCHAR(32) NOT NULL,
    chapters_moved INTEGER DEFAULT 0,
    chapters_replaced INTEGER DEFAULT 0,
    chapters_dropped INTEGER DEFAULT 0,
    detail TEXT,
    created_at TIMESTAMP DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_novel_merge_log_book_key ON novel_merge_log (book_key);
CREATE INDEX IF NOT EXISTS idx_novel_merge_log_canonical ON novel_merge_log (canonical_id);

-- 5) 归一化函数：与 Java NovelBookKeys 共用同一组样例（单测校验一致）
CREATE OR REPLACE FUNCTION novel_normalize_text(input TEXT) RETURNS TEXT AS $$
DECLARE
    value TEXT;
BEGIN
    IF input IS NULL THEN
        RETURN NULL;
    END IF;
    value := lower(input);
    -- 去空白（含全角空格）
    value := regexp_replace(value, '[[:space:]]', '', 'g');
    -- 去标点
    value := regexp_replace(value, '[【】\[\]()（）《》〈〉<>「」『』{}]', '', 'g');
    -- 去噪声词
    value := regexp_replace(value, '(更新至|连载中|已完结|全文完|完本|全本)', '', 'g');
    -- 去前导零：第01章 -> 第1章
    value := regexp_replace(value, '第0+([0-9]+)', '第\1', 'g');
    value := btrim(value);
    IF value = '' THEN
        RETURN NULL;
    END IF;
    RETURN value;
END;
$$ LANGUAGE plpgsql IMMUTABLE;

CREATE OR REPLACE FUNCTION novel_book_key(book_title TEXT, book_author TEXT) RETURNS VARCHAR(256) AS $$
DECLARE
    normalized_title TEXT;
    normalized_author TEXT;
BEGIN
    IF book_author IS NULL THEN
        RETURN NULL;
    END IF;
    normalized_author := novel_normalize_text(book_author);
    IF normalized_author IS NULL THEN
        RETURN NULL;
    END IF;
    normalized_title := novel_normalize_text(book_title);
    IF normalized_title IS NULL THEN
        RETURN NULL;
    END IF;
    RETURN normalized_title || chr(31) || normalized_author;
END;
$$ LANGUAGE plpgsql IMMUTABLE;

-- 章节匹配键：优先用「去掉章号前缀后的标题」，标题只剩章号时退回章号
CREATE OR REPLACE FUNCTION novel_chapter_key(chapter_title TEXT, chapter_no INTEGER) RETURNS VARCHAR(512) AS $$
DECLARE
    value TEXT;
BEGIN
    value := novel_normalize_text(chapter_title);
    IF value IS NOT NULL THEN
        value := regexp_replace(value, '^第[0-9]+[章节话回]', '', 'g');
        value := regexp_replace(value, '^[0-9]+[章节话回]', '', 'g');
        IF btrim(value) <> '' THEN
            RETURN btrim(value);
        END IF;
    END IF;
    IF chapter_no IS NULL OR chapter_no <= 0 THEN
        RETURN NULL;
    END IF;
    RETURN 'no:' || chapter_no::text;
END;
$$ LANGUAGE plpgsql IMMUTABLE;

-- 6) 回填 book_key / sequence_no（作者为空的一律为 NULL，不参与合并）
UPDATE novel_article
SET book_key = novel_book_key(title, author)
WHERE (book_key IS NULL OR book_key = '')
  AND author IS NOT NULL
  AND btrim(author) <> '';

UPDATE novel_chapter
SET sequence_no = chapter_no
WHERE sequence_no IS NULL;

UPDATE novel_chapter
SET source_chapter_no = chapter_no
WHERE source_chapter_no IS NULL;

-- 7) Pixiv 付费引流过滤：站点参数 schema 追加（已有环境 V3 不会自动更新）
UPDATE crawler_adapter
SET options_schema_json = jsonb_set(
        options_schema_json::jsonb,
        '{fields}',
        COALESCE(options_schema_json::jsonb -> 'fields', '[]'::jsonb) || '[
          {"key":"skipPurchaseIntro","label":"跳过简介含购买/付费引流的作品","type":"switch","default":true},
          {"key":"purchaseKeywords","label":"付费引流关键词","type":"tags","default":["购买","付费","收费","爱发电","afdian","fanbox","fantia","patreon","完整版","全文","后续请到","订阅","赞助"]}
        ]'::jsonb,
        true
    )::text
WHERE adapter = 'pixiv'
  AND options_schema_json IS NOT NULL
  AND options_schema_json <> ''
  AND NOT (COALESCE(options_schema_json::jsonb -> 'fields', '[]'::jsonb) @> '[{"key":"skipPurchaseIntro"}]'::jsonb);
