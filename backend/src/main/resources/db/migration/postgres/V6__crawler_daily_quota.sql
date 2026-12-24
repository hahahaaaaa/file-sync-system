-- V6: UAA 单账户每日章节抓取额度（见 md/UAA单账户每日抓取额度方案.md）
ALTER TABLE crawler_site_account ADD COLUMN daily_chapter_limit integer;
ALTER TABLE crawler_site_account ADD COLUMN daily_used_chapters integer NOT NULL DEFAULT 0;
ALTER TABLE crawler_site_account ADD COLUMN daily_usage_date   date;
