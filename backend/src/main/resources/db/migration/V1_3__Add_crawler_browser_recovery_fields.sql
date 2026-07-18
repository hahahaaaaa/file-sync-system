ALTER TABLE crawler_browser_instance
    ADD COLUMN IF NOT EXISTS recovery_count INTEGER DEFAULT 0;

ALTER TABLE crawler_browser_instance
    ADD COLUMN IF NOT EXISTS last_recovered_at TIMESTAMP;
