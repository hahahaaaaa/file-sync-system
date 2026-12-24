package com.synccloud.filesync.reader.dto;

import java.util.List;
import java.util.Map;

/** 备份 / 恢复的报告与远端备份包视图（v3）。 */
public final class ReaderBackupReport {

    private ReaderBackupReport() {
    }

    /**
     * 恢复报告：按类统计实际写入条数与 warnings，便于前端逐类展示。
     *
     * @param crawlerRules 采集规则实际写入条数（3 个 JSON 合计）
     * @param applied      各类别写入明细，键与 RestoreSelection 类别一致
     */
    public record Restore(String format, int bookSources, int rssSources, int shelfItems,
                          boolean engineConfig, int crawlerRules,
                          Map<String, Integer> applied, List<String> warnings) {
    }

    public record RemoteBackup(String key, Long size, String lastModified) {
    }

    public record UploadResult(String key, long size, String message, List<String> warnings) {
    }
}
