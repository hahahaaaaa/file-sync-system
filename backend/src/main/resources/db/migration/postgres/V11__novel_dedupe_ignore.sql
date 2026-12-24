-- V11: 重复整改的 L4 白名单（同名不同书，人工确认后不再参与自动合并，§B4.1 / §B4.4）
CREATE TABLE IF NOT EXISTS novel_dedupe_ignore (
    book_key VARCHAR(256) PRIMARY KEY,
    reason VARCHAR(512),
    created_at TIMESTAMP DEFAULT now()
);
