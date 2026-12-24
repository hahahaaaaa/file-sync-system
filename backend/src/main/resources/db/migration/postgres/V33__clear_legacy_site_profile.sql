-- V33: 清掉历史遗留的站点默认浏览器 profile 名字（'main' 之类的占位值）。
-- 会话已统一由 CloakBrowser Manager 的在线 profile（uuid）承担，不再用 <site>-main 这种本地命名。
-- rollback: 无法恢复原值（占位值本身无效）。

UPDATE crawler_site
SET profile_id = NULL, updated_at = now()
WHERE profile_id IS NOT NULL
  AND lower(trim(profile_id)) IN ('main', 'pixiv-main', 'rule-main', 'uaa-main');
