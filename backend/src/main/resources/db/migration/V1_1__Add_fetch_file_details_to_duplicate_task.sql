-- 添加 fetch_file_details 列到 duplicate_task 表
ALTER TABLE duplicate_task ADD COLUMN IF NOT EXISTS fetch_file_details BOOLEAN DEFAULT TRUE;