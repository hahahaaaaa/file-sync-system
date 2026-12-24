-- V3: Pixiv site seed (PostgreSQL)
-- i.pximg.net 是封面 CDN，不进域名池；由 adapter 常量维护。

INSERT INTO crawler_site(code, name, base_url, adapter, enabled, profile_id, selector_config_json, remark, created_at, updated_at)
VALUES ('pixiv', 'Pixiv 小说', 'https://www.pixiv.net/novel', 'pixiv', true, NULL,
'{"keywords":["战争"],"workLang":"zh-cn","requireR18":true,"xRestrictMax":2,"listTypes":["search","new","ranking"],"rankingModes":["daily_r18","weekly_r18"],"maxRankingPage":2,"seriesContentLimit":30,"detailRatePerMinute":15,"listRatePerMinute":20,"coverRatePerMinute":30,"acceptLanguage":"zh-CN,zh;q=0.9,ja;q=0.8","genreMap":{"0":"未指定","1":"恋爱","2":"历史","3":"科幻","4":"惊悚","6":"异世界","10":"纯文学","17":"其他"}}',
'Pixiv R-18 简体中文', now(), now())
ON CONFLICT (code) DO NOTHING;

INSERT INTO crawler_site_domain(site_code, url, purpose, kind, priority, enabled, created_at, updated_at)
VALUES ('pixiv', 'https://www.pixiv.net', 'WEB', 'PRIMARY', 0, true, now(), now())
ON CONFLICT (site_code, purpose, url) DO NOTHING;

INSERT INTO crawler_site_type_config(adapter, failure_threshold, cooldown_minutes, quota_cooldown_minutes, updated_at)
VALUES ('pixiv', 3, 10, 30, now())
ON CONFLICT (adapter) DO NOTHING;

INSERT INTO crawler_adapter(adapter, display_name, task_form_schema_json, options_schema_json)
VALUES ('pixiv', 'Pixiv 小说',
'{"fields":[{"key":"listType","label":"列表来源","type":"select","default":"search","options":["search","new","ranking","user"]},{"key":"word","label":"搜索词","type":"tags","requiredWhen":"listType=search"},{"key":"rankingMode","label":"榜单","type":"select","default":"daily_r18","options":["daily_r18","weekly_r18"],"visibleWhen":"listType=ranking"},{"key":"maxPages","label":"最大页数","type":"number","default":1},{"key":"skipCrossSiteDuplicate","label":"跳过他站重复章节","type":"switch","default":true}]}',
'{"fields":[{"key":"keywords","label":"默认关键词","type":"tags"},{"key":"workLang","label":"作品语言","type":"select","default":"zh-cn","options":["zh-cn","zh-tw","ja"]},{"key":"xRestrictMax","label":"R-18G","type":"select","default":2,"options":[1,2]},{"key":"detailRatePerMinute","label":"详情速率","type":"number","default":15}]}')
ON CONFLICT (adapter) DO NOTHING;




