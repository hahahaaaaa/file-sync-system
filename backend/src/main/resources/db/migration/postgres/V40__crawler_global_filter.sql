-- V40: 采集全局黑白名单复用 file_filter_list（不再单独维护一套任务级白名单）。
--
-- 背景（2026-12-13 任务 26 事故）：采集任务的「失败白名单」原先只存在任务的
-- request_json.options.skipSourceIds 里，每个任务各自维护一份、且只支持 sourceId/链接。
-- 用户希望黑/白名单统一在全局维护一次，所有采集任务自动生效。
--
-- 复用现有 file_filter_list 表，用新列区分「文件名单」和「采集名单」：
--   scope            FILE（默认，同步/排重的文件黑白名单）/ CRAWL（采集作品黑白名单）
--   match_type       ID（作品 ID 或完整链接）/ TITLE（书名，归一化后精确或包含）
--   site_code        站点 code；为空表示所有站点
--   enabled          CRAWL 条目是否生效（FILE 条目恒为 true，保持旧行为）
--
-- 采集侧语义：
--   * 黑名单命中 → 不采集（对应原来的 skipSourceIds）；
--   * 白名单命中 → 强制采集，覆盖黑名单与其它跳过规则；
--   * 白名单只做「豁免」，不会把采集范围收窄成只采白名单。
--
-- 旧数据：scope 默认 FILE，历史文件黑白名单行为完全不变。
--
-- rollback:
--   ALTER TABLE file_filter_list
--     DROP COLUMN IF EXISTS scope,
--     DROP COLUMN IF EXISTS match_type,
--     DROP COLUMN IF EXISTS site_code,
--     DROP COLUMN IF EXISTS enabled;

ALTER TABLE file_filter_list ADD COLUMN IF NOT EXISTS scope      varchar(16) NOT NULL DEFAULT 'FILE';
ALTER TABLE file_filter_list ADD COLUMN IF NOT EXISTS match_type varchar(16) NOT NULL DEFAULT 'ID';
ALTER TABLE file_filter_list ADD COLUMN IF NOT EXISTS site_code  varchar(32) NULL;
ALTER TABLE file_filter_list ADD COLUMN IF NOT EXISTS enabled    boolean     NOT NULL DEFAULT true;

COMMENT ON COLUMN file_filter_list.scope IS 'FILE=同步/排重文件名单（默认）；CRAWL=采集作品名单（V40）';
COMMENT ON COLUMN file_filter_list.match_type IS '采集名单的匹配方式：ID=作品ID/链接；TITLE=书名（归一化后精确或包含）（V40）';
COMMENT ON COLUMN file_filter_list.site_code IS '采集名单的站点 code；NULL 表示所有站点（V40）';
COMMENT ON COLUMN file_filter_list.enabled IS '采集名单条目是否生效；文件名单恒为 true（V40）';

-- worker 每次开任务都会拉一次采集名单，按 scope+enabled 过滤。
CREATE INDEX IF NOT EXISTS idx_file_filter_list_scope_enabled ON file_filter_list (scope, enabled);

-- 回填：把存量任务 request_json.options.skipSourceIds 汇总成全局采集黑名单，
-- 避免升级后「原本靠任务白名单跳过的坏书」重新被采。同一作品只迁一条（取最小任务号）。
INSERT INTO file_filter_list (file_id, file_name, list_type, scope, match_type, enabled, reason, created_at)
SELECT DISTINCT ON (btrim(src.id_text))
       btrim(src.id_text),
       NULL,
       'BLACKLIST',
       'CRAWL',
       'ID',
       true,
       '迁移自任务 #' || src.min_task_id || ' 的失败白名单',
       now()
FROM (
    SELECT btrim(id_text) AS id_text, min(t.id) AS min_task_id
    FROM crawler_task t
    CROSS JOIN LATERAL jsonb_array_elements_text(
            CASE
                WHEN t.request_json IS NULL OR btrim(t.request_json) = '' THEN '[]'::jsonb
                WHEN jsonb_typeof((t.request_json::jsonb) -> 'options' -> 'skipSourceIds') = 'array'
                    THEN (t.request_json::jsonb) -> 'options' -> 'skipSourceIds'
                WHEN jsonb_typeof((t.request_json::jsonb) -> 'options' -> 'skipSourceIds') = 'string'
                    THEN jsonb_build_array((t.request_json::jsonb) -> 'options' ->> 'skipSourceIds')
                ELSE '[]'::jsonb
            END
        ) AS id_text
    WHERE t.request_json IS NOT NULL
      AND btrim(t.request_json) <> ''
    GROUP BY btrim(id_text)
) AS src
WHERE src.id_text <> ''
  AND NOT EXISTS (
      SELECT 1 FROM file_filter_list f
      WHERE f.scope = 'CRAWL' AND f.list_type = 'BLACKLIST' AND f.match_type = 'ID'
        AND f.file_id = src.id_text
  )
ORDER BY btrim(src.id_text);
