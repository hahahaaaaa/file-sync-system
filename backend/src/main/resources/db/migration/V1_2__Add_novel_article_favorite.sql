CREATE TABLE IF NOT EXISTS novel_article_favorite (
    id BIGSERIAL PRIMARY KEY,
    user_id BIGINT NOT NULL,
    article_id BIGINT NOT NULL,
    favorited_at TIMESTAMP NOT NULL,
    created_at TIMESTAMP,
    CONSTRAINT uk_novel_article_favorite_user_article UNIQUE (user_id, article_id)
);

CREATE INDEX IF NOT EXISTS idx_novel_article_favorite_user_time
    ON novel_article_favorite (user_id, favorited_at);

CREATE INDEX IF NOT EXISTS idx_novel_article_favorite_article
    ON novel_article_favorite (article_id);
