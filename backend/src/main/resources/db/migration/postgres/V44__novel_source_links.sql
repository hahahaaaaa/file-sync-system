-- 仅保存附加来源，原站仍由 novel_article / novel_chapter 持有。历史同名书不自动合并。
CREATE TABLE novel_article_source (
    site_code VARCHAR(32) NOT NULL,
    source_id VARCHAR(255) NOT NULL,
    article_id BIGINT NOT NULL,
    PRIMARY KEY (site_code, source_id),
    FOREIGN KEY (article_id) REFERENCES novel_article(id) ON DELETE CASCADE
);
CREATE INDEX idx_novel_article_source_article ON novel_article_source(article_id);

-- 不同站点的章节 ID 可指向同一个已确认的正文。删除正文后允许重新补采。
CREATE TABLE novel_chapter_source (
    site_code VARCHAR(32) NOT NULL,
    source_id VARCHAR(255) NOT NULL,
    chapter_source_id VARCHAR(255) NOT NULL,
    chapter_id BIGINT NOT NULL,
    PRIMARY KEY (site_code, source_id, chapter_source_id),
    FOREIGN KEY (chapter_id) REFERENCES novel_chapter(id) ON DELETE CASCADE
);
CREATE INDEX idx_novel_chapter_source_chapter ON novel_chapter_source(chapter_id);
