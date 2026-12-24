-- V17: 在线书架保存书名 / 作者。
-- 未入库的书没有 article_id，列表原来只能拿 book_url 当书名展示（legado 的
-- url,{...} 格式会显示成一大串带请求头的地址）。加入书架时写入搜索结果里的
-- 书名与作者，入库后再由详情结果覆盖为更准确的值。
-- 不修改已执行的 V12，避免 Flyway checksum 不一致。
--
-- rollback: ALTER TABLE novel_online_shelf DROP COLUMN IF EXISTS author, DROP COLUMN IF EXISTS book_name;

ALTER TABLE novel_online_shelf
    ADD COLUMN IF NOT EXISTS book_name VARCHAR(512),
    ADD COLUMN IF NOT EXISTS author VARCHAR(255);
