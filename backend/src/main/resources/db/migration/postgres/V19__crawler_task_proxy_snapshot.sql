-- V19: SITE_DEFAULT 任务的代理快照降级为「仅展示/审计」，运行期按站点当前代理重新解析。
-- 原因：用户在站点设置里取消代理后，任务仍按创建时的快照继续走旧代理
-- （例：任务 26 一直用 LEGACY_SITE 的 proxy.example.com:10808，intro 请求 connection refused）。
-- 这里清掉存量 SITE_DEFAULT 快照，让页面与运行期都回到「站点没配代理 = 直连」。
-- SELECTED 任务的 proxy_id/proxy_name 保留：运行时据此报「任务代理已删除，请重新选择」。
UPDATE crawler_task
SET proxy_id = NULL,
    proxy_name = NULL,
    proxy_summary = NULL,
    proxy_source = NULL,
    updated_at = now()
WHERE COALESCE(proxy_mode, 'SITE_DEFAULT') = 'SITE_DEFAULT';
