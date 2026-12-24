-- V43: 小说章节支持「分卷」。
--
-- 背景（2026-12-14）：UAA 的目录接口本身就是「卷(type=2) → 章节(type=1)」两层结构，
-- 实测《赘婿的荣耀》(925266579644616704) 返回 65 个卷节点 + 1995 个章节节点，
-- 每卷内部章号都从「第1章」重新开始。旧实现只收 type=1，卷名与卷边界全丢，
-- 导致目录里出现 65 个「第1章」、chapter_no 从 2 开始且中间留 69 个空号。
--
-- novel_chapter 新增三列：
--   volume_source_id  卷节点在源站的 id（UAA 的 type=2 节点 id）
--   volume_no         卷序号，按目录顺序从 1 开始
--   volume_title      卷名，如「第四十四卷」
--
-- 没有分卷的站点这两个值保持 NULL，前端按「未分卷」整本平铺展示。
--
-- rollback:
--   ALTER TABLE novel_chapter
--     DROP COLUMN IF EXISTS volume_source_id,
--     DROP COLUMN IF EXISTS volume_no,
--     DROP COLUMN IF EXISTS volume_title;

ALTER TABLE novel_chapter ADD COLUMN IF NOT EXISTS volume_source_id varchar(128) NULL;
ALTER TABLE novel_chapter ADD COLUMN IF NOT EXISTS volume_no        integer      NULL;
ALTER TABLE novel_chapter ADD COLUMN IF NOT EXISTS volume_title     varchar(255) NULL;

COMMENT ON COLUMN novel_chapter.volume_source_id IS '卷节点在源站的 id（UAA type=2），无分卷为 NULL（V43）';
COMMENT ON COLUMN novel_chapter.volume_no IS '卷序号，按目录顺序从 1 开始（V43）';
COMMENT ON COLUMN novel_chapter.volume_title IS '卷名，如「第四十四卷」（V43）';

-- 阅读器目录按「卷 → 章号」顺序渲染，覆盖这个组合查询。
CREATE INDEX IF NOT EXISTS idx_novel_chapter_article_volume
    ON novel_chapter (article_id, volume_no, chapter_no);
