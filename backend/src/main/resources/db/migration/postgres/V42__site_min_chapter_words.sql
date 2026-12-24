-- 章节最少字数阈值下沉到站点参数：前端「站点设置 → 站点参数」可直接改，不必编辑正在运行的任务。
-- 任务 options.minChapterWords 仍优先；站点没配时由 worker 落到默认 400。
UPDATE crawler_adapter
SET options_schema_json = jsonb_set(
        options_schema_json::jsonb,
        '{fields}',
        COALESCE(options_schema_json::jsonb -> 'fields', '[]'::jsonb) || '[
          {"key":"minChapterWords","type":"number","label":"章节最少字数（0 = 不过滤）","default":400}
        ]'::jsonb,
        true
    )::text
WHERE adapter IN ('uaa', 'pixiv')
  AND options_schema_json IS NOT NULL
  AND options_schema_json <> ''
  AND NOT (COALESCE(options_schema_json::jsonb -> 'fields', '[]'::jsonb) @> '[{"key":"minChapterWords"}]'::jsonb);
