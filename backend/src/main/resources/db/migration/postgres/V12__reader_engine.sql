-- V12: reader 引擎接入（书源 / 自有在线书架 / 引擎单行配置）
-- 说明：V9 从未存在（书源引擎表原计划落在 V9），本迁移自 V12 起独立提供。
-- 书源规则字段全结构化，rule_json 保留原始 JSON，用于回放、上游对比与未识别字段兜底。

-- 1) 书源表（不设引擎类型列、不设浏览器配置标识列）
CREATE TABLE IF NOT EXISTS crawler_book_source (
    id                  BIGSERIAL PRIMARY KEY,
    book_source_url     VARCHAR(512) NOT NULL,
    name                VARCHAR(255),
    book_source_type    VARCHAR(32),
    enabled             BOOLEAN NOT NULL DEFAULT FALSE,
    enabled_for_reader  BOOLEAN NOT NULL DEFAULT FALSE,
    status              VARCHAR(32),
    last_error          VARCHAR(1024),
    version             BIGINT NOT NULL DEFAULT 0,
    search_url          TEXT,
    explore_url         TEXT,
    rule_search         TEXT,
    rule_book_info      TEXT,
    rule_toc            TEXT,
    rule_content        TEXT,
    header              TEXT,
    login_url           TEXT,
    book_url_pattern    TEXT,
    concurrent_rate     TEXT,
    rule_json           TEXT,
    created_at          TIMESTAMP DEFAULT now(),
    updated_at          TIMESTAMP DEFAULT now(),
    CONSTRAINT uk_crawler_book_source_url UNIQUE (book_source_url)
);
CREATE INDEX IF NOT EXISTS idx_crawler_book_source_reader ON crawler_book_source (enabled_for_reader);
CREATE INDEX IF NOT EXISTS idx_crawler_book_source_status ON crawler_book_source (status);

-- 2) 自有在线书架（唯一键 book_url + book_source_id；article_id 图书入库后回填；
--    book_source_id 只作逻辑外键，不建物理 FK；不承接任何 reader Book 模型字段）
CREATE TABLE IF NOT EXISTS novel_online_shelf (
    id                BIGSERIAL PRIMARY KEY,
    book_url          VARCHAR(768) NOT NULL,
    book_source_id    BIGINT NOT NULL,
    article_id        BIGINT NULL,
    group_name        VARCHAR(128),
    sort_order        INTEGER NOT NULL DEFAULT 0,
    custom_cover_url  VARCHAR(1024),
    use_replace_rule  BOOLEAN NOT NULL DEFAULT FALSE,
    created_at        TIMESTAMP DEFAULT now(),
    updated_at        TIMESTAMP DEFAULT now(),
    CONSTRAINT uk_novel_online_shelf UNIQUE (book_url, book_source_id)
);
CREATE INDEX IF NOT EXISTS idx_novel_online_shelf_article ON novel_online_shelf (article_id);

-- 3) 引擎单行配置（固定 id=1；不复用 reader_connection_config）
CREATE TABLE IF NOT EXISTS reader_engine_config (
    id                  BIGINT PRIMARY KEY,
    browser_profile_id  VARCHAR(128) NULL,
    updated_at          TIMESTAMP DEFAULT now()
);
INSERT INTO reader_engine_config (id, browser_profile_id)
VALUES (1, NULL)
ON CONFLICT (id) DO NOTHING;
