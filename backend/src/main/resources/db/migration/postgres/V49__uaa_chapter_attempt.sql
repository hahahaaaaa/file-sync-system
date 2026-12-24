CREATE TABLE IF NOT EXISTS crawler_chapter_attempt (
    account_id BIGINT NOT NULL,
    attempt_id VARCHAR(64) NOT NULL,
    task_id BIGINT,
    usage_date DATE NOT NULL,
    allowed BOOLEAN NOT NULL,
    used_count INTEGER NOT NULL,
    limit_count INTEGER,
    remaining_count INTEGER,
    released BOOLEAN NOT NULL DEFAULT FALSE,
    PRIMARY KEY (account_id, attempt_id)
);
