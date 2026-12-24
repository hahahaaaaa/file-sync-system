CREATE TABLE backup_plan (
    id VARCHAR(36) PRIMARY KEY,
    name VARCHAR(120) NOT NULL,
    scope_json TEXT NOT NULL,
    account_ref VARCHAR(256) NOT NULL,
    prefix VARCHAR(400) NOT NULL,
    cron_expression VARCHAR(120) NOT NULL,
    zone_id VARCHAR(80) NOT NULL,
    retention_count INTEGER NOT NULL,
    retry_max INTEGER NOT NULL,
    enabled BOOLEAN NOT NULL,
    next_run BIGINT NOT NULL
);

CREATE TABLE backup_job (
    id VARCHAR(36) PRIMARY KEY,
    plan_id VARCHAR(36),
    kind VARCHAR(24) NOT NULL,
    status VARCHAR(24) NOT NULL,
    summary TEXT NOT NULL,
    account_ref VARCHAR(256),
    remote_key VARCHAR(900),
    created_ms BIGINT NOT NULL,
    size_bytes BIGINT,
    digest VARCHAR(64),
    detail VARCHAR(500)
);
CREATE INDEX idx_backup_job_plan ON backup_job(plan_id, created_ms);
