-- V16: 书源只保留一个启用开关，并把存量书源全部启用。
-- 背景：原先 enabled（书源本身）与 enabled_for_reader（引擎灰度）是两个开关，
-- 用户口径是「启用书源就是在启用引擎」。此后 enabled 为唯一事实来源，
-- enabled_for_reader 降级为兼容镜像列，所有写入处保证两列同值。
-- 不修改已执行的 V12，避免 Flyway checksum 不一致。
--
-- rollback：本迁移把存量统一置为 TRUE，未在库内保留迁移前的逐行开关值。
-- 如需恢复迁移前状态，用迁移前备份的 crawler_book_source 表按 book_source_url
-- 回写 enabled / enabled_for_reader；无备份时按页面逐条关闭即可。

UPDATE crawler_book_source
   SET enabled = TRUE,
       enabled_for_reader = TRUE
 WHERE enabled IS DISTINCT FROM TRUE
    OR enabled_for_reader IS DISTINCT FROM TRUE;
