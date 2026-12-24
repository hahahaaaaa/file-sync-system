-- 手工回滚 V3（PostgreSQL）
DELETE FROM crawler_site_domain WHERE site_code = 'pixiv';
DELETE FROM crawler_site_type_config WHERE adapter = 'pixiv';
DELETE FROM crawler_adapter WHERE adapter = 'pixiv';
DELETE FROM crawler_site WHERE code = 'pixiv';
