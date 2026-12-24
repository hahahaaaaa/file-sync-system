-- V4: SIS001 HTTP/浏览器切换改由站点参数控制，默认 HTTP。
UPDATE crawler_adapter
SET options_schema_json = '{"fields":[{"key":"useBrowser","label":"使用浏览器抓取（关闭时走 HTTP 直连）","type":"switch","default":false}]}'
WHERE adapter = 'sis001';
