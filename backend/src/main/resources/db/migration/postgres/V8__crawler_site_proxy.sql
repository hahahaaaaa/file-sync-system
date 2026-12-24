-- V8: 站点代理 + 任务代理来源快照（见 md/爬虫代理优先级与小说去重整改方案-2026-11-05.md §A5）
ALTER TABLE crawler_site ADD COLUMN IF NOT EXISTS proxy_id BIGINT;
CREATE INDEX IF NOT EXISTS idx_crawler_site_proxy ON crawler_site(proxy_id);

ALTER TABLE crawler_task ADD COLUMN IF NOT EXISTS proxy_source VARCHAR(32);
ALTER TABLE crawler_task ADD COLUMN IF NOT EXISTS effective_proxy_source VARCHAR(32);
ALTER TABLE crawler_task ADD COLUMN IF NOT EXISTS effective_proxy_summary VARCHAR(255);

-- ENV_FALLBACK 废弃（代理只来自页面配置）：存量任务改为跟随站点代理
UPDATE crawler_task
SET proxy_mode = 'SITE_DEFAULT', updated_at = now()
WHERE proxy_mode = 'ENV_FALLBACK';

-- 只清理 SITE_DEFAULT 任务引用的已删除代理：运行时重新解析站点代理。
-- SELECTED 任务保留 proxy_id / proxy_name：运行时据此报「任务代理已删除，请重新选择」，
-- 页面也能显示被删除的是哪个代理。若清空，现有代码在 proxyId 为空时返回 null，会变成静默直连。
UPDATE crawler_task t
SET proxy_id = NULL,
    proxy_name = NULL,
    proxy_summary = NULL,
    proxy_source = NULL,
    updated_at = now()
WHERE t.proxy_id IS NOT NULL
  AND COALESCE(t.proxy_mode, 'SITE_DEFAULT') = 'SITE_DEFAULT'
  AND NOT EXISTS (SELECT 1 FROM crawler_proxy p WHERE p.id = t.proxy_id);

UPDATE crawler_browser_instance i
SET proxy_id = NULL,
    updated_at = now()
WHERE i.proxy_id IS NOT NULL
  AND NOT EXISTS (SELECT 1 FROM crawler_proxy p WHERE p.id = i.proxy_id);
