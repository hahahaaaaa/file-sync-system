-- V13: 章节音频地址
-- 音频书源的正文地址写入 audio_url，content_text 留空；novel_chapter 的 content_state 列已在 V5 存在。
ALTER TABLE novel_chapter ADD COLUMN IF NOT EXISTS audio_url VARCHAR(1024) NULL;
