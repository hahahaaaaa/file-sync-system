-- V30: 漫画登录态改走 UAA 站点账户池（crawler_site_account），不再单独维护漫画凭证表。
--
-- 背景：漫画与小说共用同一批 UAA 账号（优先级 / 冷却 / 每日额度 / 会员开关），
-- 单独一张 uaa_comic_credential 会让「站点账户」页里看到的账号与漫画实际用的账号不一致。
-- 代码侧已删除 UaaComicCredentialProvider 与 /comic/credential 接口。
--
-- rollback: 需要恢复时重建 V28 的表结构（见 V28__uaa_comic_credential.sql）。

DROP TABLE IF EXISTS uaa_comic_credential;
