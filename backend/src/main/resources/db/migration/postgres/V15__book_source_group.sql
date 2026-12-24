-- V15: 书源分组（G34 书源管理：分组筛选 / 分组删除）
-- 不修改已执行的 V12，避免 Flyway checksum 不一致。
-- 内核 BookSource.kt 的 bookSourceGroup 原先只保存在 rule_json 原始 JSON 里，
-- 这里补一列并从存量 rule_json 回填，供列表筛选与按分组批量删除使用。
ALTER TABLE crawler_book_source
    ADD COLUMN IF NOT EXISTS book_source_group VARCHAR(128);

CREATE INDEX IF NOT EXISTS idx_crawler_book_source_group
    ON crawler_book_source (book_source_group);

-- 逐行回填：单条历史规则 JSON 损坏时跳过，不阻断迁移。
DO $$
DECLARE
    r RECORD;
    g TEXT;
BEGIN
    FOR r IN
        SELECT id, rule_json
          FROM crawler_book_source
         WHERE book_source_group IS NULL
           AND rule_json LIKE '%"bookSourceGroup"%'
    LOOP
        BEGIN
            g := NULLIF(BTRIM(r.rule_json::jsonb ->> 'bookSourceGroup'), '');
            IF g IS NOT NULL THEN
                UPDATE crawler_book_source
                   SET book_source_group = LEFT(g, 128)
                 WHERE id = r.id;
            END IF;
        EXCEPTION WHEN OTHERS THEN
            -- 损坏规则保持未分组，由后续重新导入修正
            NULL;
        END;
    END LOOP;
END $$;
