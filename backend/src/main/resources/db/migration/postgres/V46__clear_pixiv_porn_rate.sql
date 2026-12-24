-- 仅清理 Pixiv 旧适配器写入的 100，保留同书其他来源的真实比率。
UPDATE novel_article SET porn_rate = NULL WHERE site_code = 'pixiv' AND porn_rate = 100;
UPDATE novel_chapter c SET porn_rate = NULL
FROM novel_article a
WHERE c.article_id = a.id AND c.porn_rate = 100
  AND COALESCE(NULLIF(c.source_site, ''), a.site_code) = 'pixiv';
