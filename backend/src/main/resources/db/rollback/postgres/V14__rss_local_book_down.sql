-- V14 回滚：RSS 订阅源 / RSS 文章 / 本地书籍（按建表相反顺序删除）
DROP TABLE IF EXISTS local_book;
DROP TABLE IF EXISTS rss_article;
DROP TABLE IF EXISTS rss_source;
