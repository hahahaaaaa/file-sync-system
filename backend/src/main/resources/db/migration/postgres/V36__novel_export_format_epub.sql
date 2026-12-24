-- V36: 小说导出格式补 EPUB（2026-11-29 导出 EPUB 报错的根因）
-- 实体 NovelExportJob.Format 早已有 EPUB、导出服务也实现了 EpubWriter，
-- 但库里的 check 约束仍只允许 TXT/MARKDOWN/HTML/JSON：
--   ERROR: new row for relation "novel_export_job" violates check constraint
--          "novel_export_job_format_check"
-- 这里把约束补成与枚举一致。
--
-- rollback: ALTER TABLE novel_export_job DROP CONSTRAINT IF EXISTS novel_export_job_format_check;
--           ALTER TABLE novel_export_job ADD CONSTRAINT novel_export_job_format_check
--             CHECK (format IN ('TXT','MARKDOWN','HTML','JSON'));

ALTER TABLE novel_export_job DROP CONSTRAINT IF EXISTS novel_export_job_format_check;
ALTER TABLE novel_export_job
    ADD CONSTRAINT novel_export_job_format_check
    CHECK (format IN ('TXT', 'MARKDOWN', 'HTML', 'JSON', 'EPUB'));
