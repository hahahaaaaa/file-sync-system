-- V38: Pixiv 书名黑名单（站点参数 skipTitles）。
-- 背景：「五等分的雨姐」这类系列名在站内被大量套用（实测同名 29 个系列、sourceId 与作者各不相同），
-- 内容与书名无关，逐个 sourceId 拉黑不现实。这里给站点参数 schema 追加一个 tags 字段，页面可配，
-- worker 在列表层（buildRefs）与详情层（ParseDetail）两处拦截，命中即整本不抓。
-- 取值优先级：任务 options.skipTitles > 站点参数 skipTitles（同 AGENTS.md 的站点级采集参数范式）。
-- rollback: 见同目录 rollback 说明；如需回退，从 fields 中移除 {"key":"skipTitles"} 项即可。

UPDATE crawler_adapter
SET options_schema_json = jsonb_set(
        options_schema_json::jsonb,
        '{fields}',
        COALESCE(options_schema_json::jsonb -> 'fields', '[]'::jsonb) || '[
          {"key":"skipTitles","label":"书名黑名单（命中即整本不抓）","type":"tags","default":[]}
        ]'::jsonb,
        true
    )::text
WHERE adapter = 'pixiv'
  AND options_schema_json IS NOT NULL
  AND options_schema_json <> ''
  AND NOT (COALESCE(options_schema_json::jsonb -> 'fields', '[]'::jsonb) @> '[{"key":"skipTitles"}]'::jsonb);
