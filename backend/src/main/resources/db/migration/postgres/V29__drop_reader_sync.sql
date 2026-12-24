-- V29: 需求 7「Reader 联动」外部推送链路下线，清理三张同步表（D24）。
-- 注意：本系统自带阅读器 / 书源 / 在线阅读 / 书架 / reader-engine / /reader/backup /
-- /reader/engine-config 全部保留，仅删除推送到外部 Reader / reader3 服务的配置与同步数据。
--
-- rollback: 无法回滚（数据删除）。如需恢复，从备份还原
--   reader_connection_config / reader_sync_state / reader_sync_history 三表。

DROP TABLE IF EXISTS reader_sync_history;
DROP TABLE IF EXISTS reader_sync_state;
DROP TABLE IF EXISTS reader_connection_config;
