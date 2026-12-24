-- V20: SIS001 详情页「纯评论页」提前收工阈值改为站点参数（页面「站点设置 → 适配器参数」可配）。
-- 语义：连续 N 页没有任何可入库楼层就停止翻页；0 表示关闭提前收工、一直翻到 maxpage。
-- 默认 2：既跳过整段评论区，又不会因为章节之间夹了一页读者回复就截断。
-- 取值优先级：任务 options.detailCommentPageLimit > 站点参数 > 默认 2（见 worker sis001.DetailCommentPageLimit）。
UPDATE crawler_adapter
SET options_schema_json = '{"fields":[{"key":"useBrowser","label":"使用浏览器抓取（关闭时走 HTTP 直连）","type":"switch","default":false},{"key":"detailCommentPageLimit","label":"纯评论页提前收工（连续 N 页无正文即停止翻页，0 = 翻到底）","type":"number","default":2}]}'
WHERE adapter = 'sis001';
