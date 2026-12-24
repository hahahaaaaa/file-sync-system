CREATE TABLE backup_key_config (
    id INTEGER PRIMARY KEY,
    sealed_key TEXT,
    revision BIGINT NOT NULL
);
INSERT INTO backup_key_config (id, revision) VALUES (1, 0);
