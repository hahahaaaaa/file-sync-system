-- V34: 修正章节 content_state 与正文是否存在的偏差。
-- READY = 有正文（content_text / audio_url / image_object_keys / 拆分后的 segment 任一处有内容）
-- PENDING = 只有目录壳（阅读页「未缓存」角标据此显示）。
-- rollback: 无法恢复原值（原值本身是错的）。

UPDATE novel_chapter c
SET content_state = 'READY', updated_at = now()
WHERE (c.content_state IS NULL OR c.content_state <> 'READY')
  AND (coalesce(c.content_text, '') <> ''
       OR coalesce(c.audio_url, '') <> ''
       OR coalesce(c.image_object_keys, '') <> ''
       OR EXISTS (SELECT 1 FROM novel_content_segment s WHERE s.chapter_id = c.id));

UPDATE novel_chapter c
SET content_state = 'PENDING', updated_at = now()
WHERE c.content_state = 'READY'
  AND coalesce(c.content_text, '') = ''
  AND coalesce(c.audio_url, '') = ''
  AND coalesce(c.image_object_keys, '') = ''
  AND NOT EXISTS (SELECT 1 FROM novel_content_segment s WHERE s.chapter_id = c.id);
