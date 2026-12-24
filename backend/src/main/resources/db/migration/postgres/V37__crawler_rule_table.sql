-- V37: 采集规则（正文替换 / 解析口径 / 目录规则）从本地 JSON 文件迁移到数据库。
--
-- 背景：CrawlerRuleService 原先读写 ./data/crawler/rules/exportReplaceRule.json 等 3 个文件，
--       容器重建、卷丢失或多实例部署都会导致规则丢失/不一致，也无法并发安全地增删改。
--       本次改为单表 crawler_rule：同一张表按 rule_type 区分三类规则，payload 保留原始 JSON，
--       replace 规则的关键字段（pattern/replacement/is_regex…）同时落成列，便于查询与去重。
--
-- 初始数据由应用启动时的规则迁移器（CrawlerRuleFileImporter）从旧 JSON 一次性导入，
-- 本迁移只建表，不插入数据（避免把 4 万行规则硬编码进 SQL）。
--
-- rollback: DROP TABLE crawler_rule;

CREATE TABLE IF NOT EXISTS crawler_rule (
    id               bigserial     PRIMARY KEY,
    rule_type        varchar(16)   NOT NULL,
    rule_group       varchar(64)   NULL,
    name             varchar(255)  NULL,
    enabled          boolean       NOT NULL DEFAULT TRUE,
    is_regex         boolean       NOT NULL DEFAULT FALSE,
    pattern          text          NULL,
    replacement      text          NULL,
    scope            varchar(32)   NULL,
    scope_content    boolean       NULL,
    scope_title      boolean       NULL,
    timeout_ms       integer       NULL,
    rule_key         varchar(128)  NULL,
    sort_order       integer       NOT NULL DEFAULT 0,
    payload          text          NOT NULL,
    created_at       timestamp     NOT NULL DEFAULT now(),
    updated_at       timestamp     NOT NULL DEFAULT now()
);

-- 同一类型内按顺序取（worker / 阅读器都依赖顺序）
CREATE INDEX IF NOT EXISTS idx_crawler_rule_type_order ON crawler_rule (rule_type, sort_order, id);
-- 导入去重：同类型 + 同 pattern + 同 key 视为同一条
CREATE INDEX IF NOT EXISTS idx_crawler_rule_dedupe ON crawler_rule (rule_type, rule_key, name);
CREATE INDEX IF NOT EXISTS idx_crawler_rule_pattern ON crawler_rule (rule_type, pattern);

COMMENT ON TABLE  crawler_rule              IS '采集规则（replace/toc/pattern 三类统一表，V37）';
COMMENT ON COLUMN crawler_rule.rule_type    IS 'replace=正文替换 / toc=目录规则 / pattern=解析口径';
COMMENT ON COLUMN crawler_rule.rule_group   IS '页面上展示的分组名';
COMMENT ON COLUMN crawler_rule.pattern      IS '匹配内容：replace/toc 为字面量或正则，pattern 为点分键对应的正则';
COMMENT ON COLUMN crawler_rule.rule_key     IS '仅解析口径规则使用，形如 sis001.chapter.statusHeading';
COMMENT ON COLUMN crawler_rule.sort_order   IS '同类型内的执行顺序';
COMMENT ON COLUMN crawler_rule.payload      IS '规则完整 JSON（保留未建模字段，读出来直接返回给前端）';
