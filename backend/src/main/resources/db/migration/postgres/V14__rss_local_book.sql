-- V14: RSS 订阅源 / RSS 文章 / 本地书籍

-- 1) RSS 订阅源
CREATE TABLE IF NOT EXISTS rss_source (
    id           BIGSERIAL PRIMARY KEY,
    source_url   VARCHAR(768) NOT NULL,
    name         VARCHAR(255),
    source_json  TEXT,
    enabled      BOOLEAN NOT NULL DEFAULT FALSE,
    last_error   VARCHAR(1024),
    created_at   TIMESTAMP DEFAULT now(),
    updated_at   TIMESTAMP DEFAULT now(),
    CONSTRAINT uk_rss_source_url UNIQUE (source_url)
);
CREATE INDEX IF NOT EXISTS idx_rss_source_enabled ON rss_source (enabled);

-- 2) RSS 文章（同一订阅源内 article_url 唯一，source_id 为逻辑外键）
CREATE TABLE IF NOT EXISTS rss_article (
    id            BIGSERIAL PRIMARY KEY,
    source_id     BIGINT NOT NULL,
    article_url   VARCHAR(768) NOT NULL,
    title         VARCHAR(512),
    summary       TEXT,
    content       TEXT,
    published_at  TIMESTAMP NULL,
    created_at    TIMESTAMP DEFAULT now(),
    CONSTRAINT uk_rss_article UNIQUE (source_id, article_url)
);
CREATE INDEX IF NOT EXISTS idx_rss_article_published ON rss_article (published_at);

-- 3) 本地书籍（file_path 唯一；article_id 入库后回填）
CREATE TABLE IF NOT EXISTS local_book (
    id          BIGSERIAL PRIMARY KEY,
    file_path   VARCHAR(1024) NOT NULL,
    file_hash   VARCHAR(128),
    title       VARCHAR(512),
    author      VARCHAR(255),
    book_type   VARCHAR(32),
    size_bytes  BIGINT,
    article_id  BIGINT NULL,
    created_at  TIMESTAMP DEFAULT now(),
    updated_at  TIMESTAMP DEFAULT now(),
    CONSTRAINT uk_local_book_path UNIQUE (file_path)
);
CREATE INDEX IF NOT EXISTS idx_local_book_article ON local_book (article_id);
CREATE INDEX IF NOT EXISTS idx_local_book_hash ON local_book (file_hash);
