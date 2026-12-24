-- V28: 漫画站点登录态凭证（D12 / D22）。token 加密存储，不明文下发前端。
--
-- rollback: DROP TABLE IF EXISTS uaa_comic_credential;

CREATE TABLE IF NOT EXISTS uaa_comic_credential (
    id               BIGSERIAL PRIMARY KEY,
    site_code        VARCHAR(32) NOT NULL,
    account_ref      VARCHAR(128) NOT NULL,
    token_encrypted  TEXT,
    token_expires_at TIMESTAMP,
    login_name       VARCHAR(128),
    status           VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
    last_verified_at TIMESTAMP,
    created_at       TIMESTAMP DEFAULT now(),
    updated_at       TIMESTAMP DEFAULT now(),
    CONSTRAINT uk_uaa_comic_credential UNIQUE (site_code, account_ref)
);
