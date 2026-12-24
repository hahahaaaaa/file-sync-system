-- 手工回滚 V2（PostgreSQL）。执行前备份；若同站点存在多账号，先人工清理再恢复唯一约束。
DROP TABLE IF EXISTS crawler_site_domain;
DROP TABLE IF EXISTS crawler_site_type_config;
DROP TABLE IF EXISTS crawler_adapter;

ALTER TABLE crawler_task DROP COLUMN IF EXISTS used_account_id;
ALTER TABLE crawler_task DROP COLUMN IF EXISTS used_account_label;
ALTER TABLE crawler_task DROP COLUMN IF EXISTS used_domain;
ALTER TABLE crawler_task DROP COLUMN IF EXISTS pause_reason;
ALTER TABLE crawler_task DROP COLUMN IF EXISTS paused_at;
ALTER TABLE crawler_task DROP CONSTRAINT IF EXISTS ck_crawler_task_status;
ALTER TABLE crawler_task ADD CONSTRAINT crawler_task_status_check
  CHECK (status IN ('PENDING','RUNNING','SUCCESS','FAILED'));

ALTER TABLE crawler_site DROP COLUMN IF EXISTS last_verified_at;
ALTER TABLE crawler_site DROP COLUMN IF EXISTS last_result;
ALTER TABLE crawler_site DROP COLUMN IF EXISTS last_error;
ALTER TABLE crawler_site DROP COLUMN IF EXISTS remark;
ALTER TABLE crawler_site DROP COLUMN IF EXISTS deleted_at;
ALTER TABLE crawler_site DROP COLUMN IF EXISTS profile_id;

ALTER TABLE crawler_site_account ADD COLUMN enabled boolean NOT NULL DEFAULT true;
UPDATE crawler_site_account SET enabled = false WHERE status = 'DISABLED';
ALTER TABLE crawler_site_account DROP COLUMN IF EXISTS label;
ALTER TABLE crawler_site_account DROP COLUMN IF EXISTS priority;
ALTER TABLE crawler_site_account DROP COLUMN IF EXISTS status;
ALTER TABLE crawler_site_account DROP COLUMN IF EXISTS failure_count;
ALTER TABLE crawler_site_account DROP COLUMN IF EXISTS cooldown_until;
ALTER TABLE crawler_site_account DROP COLUMN IF EXISTS last_used_at;
ALTER TABLE crawler_site_account DROP COLUMN IF EXISTS last_error_code;
DROP INDEX IF EXISTS idx_crawler_site_account_site_priority;
ALTER TABLE crawler_site_account ADD CONSTRAINT uk_crawler_site_account_site UNIQUE (site_code);
