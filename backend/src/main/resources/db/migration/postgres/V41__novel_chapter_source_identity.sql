-- V41：章节身份三元组（来源 + 源内序号）+ 软合并 + 任务新增章数
--
-- 背景：同一本书在 uaa / pixiv 两个来源各有一套章号，chapter_no 既是展示值又被当排序键，
--       导致两源章节交错、去重键对不上。这里把「来源 + 源内目录序号」抽成真正的身份，
--       chapter_no 降级为纯展示值。
--
-- 顺序要求：本迁移必须在应用启动前执行；2.1 的唯一索引若因存量冲突建不上，
--           依赖 V41 之后的运维脚本先重排 source_seq 再建索引（脚本见 md/章节模型整改实现文档）。

ALTER TABLE novel_chapter ADD COLUMN IF NOT EXISTS source_site VARCHAR(32);
ALTER TABLE novel_chapter ADD COLUMN IF NOT EXISTS source_seq INTEGER;
ALTER TABLE novel_chapter ADD COLUMN IF NOT EXISTS chapter_role VARCHAR(16) DEFAULT 'main';
ALTER TABLE novel_chapter ADD COLUMN IF NOT EXISTS merged_into_id BIGINT;

COMMENT ON COLUMN novel_chapter.source_site IS '来源站点（uaa/pixiv/sis001…）；抓取时写入';
COMMENT ON COLUMN novel_chapter.source_seq IS '源内目录序号（1 起）；抓取时写入，存量按 source_id 升序回填';
COMMENT ON COLUMN novel_chapter.chapter_role IS 'main=正篇 extra=番外/特别篇 collection=多章合集（待切分）';
COMMENT ON COLUMN novel_chapter.merged_into_id IS '软合并目标章 id；非空表示已被覆盖，读取时过滤';

-- 过渡回填来源：uaa 的 source_id 是 19 位章节 id，pixiv 是 7~8 位作品 id。
UPDATE novel_chapter
   SET source_site = CASE WHEN length(source_id) >= 15 THEN 'uaa' ELSE 'pixiv' END
 WHERE source_site IS NULL
   AND source_id IS NOT NULL
   AND source_id ~ '^[0-9]+$';

-- 过渡回填源内序号：按 source_id 数值升序近似源内目录顺序（实测与正文对齐结果逆序 <=1.2%）。
WITH ranked AS (
    SELECT id,
           row_number() OVER (PARTITION BY article_id, source_site
                              ORDER BY (source_id)::numeric, id) AS rn
      FROM novel_chapter
     WHERE source_id ~ '^[0-9]+$'
       AND source_site IS NOT NULL
       AND source_seq IS NULL
)
UPDATE novel_chapter c
   SET source_seq = r.rn
  FROM ranked r
 WHERE c.id = r.id;

-- 读取主索引：目录/阅读器统一走 (article_id, sequence_no)
CREATE INDEX IF NOT EXISTS idx_novel_chapter_seq
    ON novel_chapter (article_id, sequence_no, id);

-- 身份唯一索引：存量若已有冲突，这条会失败，属预期保护（先跑运维脚本重排再建）。
CREATE UNIQUE INDEX IF NOT EXISTS uk_novel_chapter_source
    ON novel_chapter (article_id, source_site, source_seq)
 WHERE source_seq IS NOT NULL;

-- 第 5 条：新增章数（与 saved_chapter_count「处理量」区分）
ALTER TABLE crawler_task ADD COLUMN IF NOT EXISTS inserted_chapter_count INTEGER NOT NULL DEFAULT 0;
