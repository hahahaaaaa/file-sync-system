-- V6 回滚：UAA 单账户每日章节抓取额度
ALTER TABLE crawler_site_account DROP COLUMN daily_usage_date;
ALTER TABLE crawler_site_account DROP COLUMN daily_used_chapters;
ALTER TABLE crawler_site_account DROP COLUMN daily_chapter_limit;
