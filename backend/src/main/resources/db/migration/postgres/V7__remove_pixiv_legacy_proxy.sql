-- V7: 删除 Pixiv 隐藏的站点代理（selector_config_json.proxy）
-- 代理只来自页面「代理配置」（crawler_proxy 表），不再使用站点参数里的隐藏字段。
-- 不要修改已执行过的 V3__pixiv_site.sql：新环境仍由 V3 写入，再由本迁移删除。
UPDATE crawler_site
SET selector_config_json = (selector_config_json::jsonb - 'proxy')::text,
    updated_at = now()
WHERE code = 'pixiv'
  AND selector_config_json IS NOT NULL
  AND selector_config_json <> '';
