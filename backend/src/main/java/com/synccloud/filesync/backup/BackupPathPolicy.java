package com.synccloud.filesync.backup;

import com.synccloud.filesync.exception.BusinessException;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * 备份远端 key 生成策略（D7）。
 *
 * <p>默认 key = {@code {prefix}/{fileName}}，与历史 WebDAV 备份包位置一致（reader-backups/）；
 * 「按账户 / 日期分目录」默认关闭，仅当页面显式开启时才插入对应段：
 * {@code {prefix}/{account}/{yyyyMM}/{fileName}}。
 * 文件名规则不变：{@code fss-reader-{yyyyMMdd-HHmmss}-{contentHash前8位}.json}。
 */
@Component
public class BackupPathPolicy {

    public static final String DEFAULT_PREFIX = "reader-backups";
    private static final DateTimeFormatter FILE_TIME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("yyyyMM");

    public String buildKey(String prefix, boolean accountSegment, boolean dateSegment,
                           String accountLabel, LocalDateTime now, String contentHash) {
        StringBuilder key = new StringBuilder(normalizePrefix(prefix));
        if (accountSegment) {
            key.append('/').append(safeSegment(accountLabel, "account"));
        }
        if (dateSegment) {
            key.append('/').append(MONTH.format(now == null ? LocalDateTime.now() : now));
        }
        key.append('/').append(fileName(now, contentHash));
        return key.toString();
    }

    public String fileName(LocalDateTime now, String contentHash) {
        LocalDateTime time = now == null ? LocalDateTime.now() : now;
        String hash = contentHash == null || contentHash.isBlank()
                ? "00000000"
                : contentHash.replace("sha256:", "");
        if (hash.length() > 8) {
            hash = hash.substring(0, 8);
        }
        return "fss-reader-" + FILE_TIME.format(time) + "-" + hash.toLowerCase() + ".json";
    }

    /** 前缀规范化：去掉首尾斜杠；空值回落到默认前缀；拒绝 .. 与绝对路径式非法值。 */
    public String normalizePrefix(String prefix) {
        String value = prefix == null || prefix.isBlank() ? DEFAULT_PREFIX : prefix.trim();
        value = value.replace('\\', '/');
        while (value.startsWith("/")) {
            value = value.substring(1);
        }
        while (value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        if (value.isBlank()) {
            return DEFAULT_PREFIX;
        }
        if (value.contains("..")) {
            throw new BusinessException("远端前缀不合法（不允许 ..）: " + prefix);
        }
        return value;
    }

    /** 目录段只保留安全字符，避免远端路径注入。 */
    public String safeSegment(String value, String fallback) {
        String text = value == null ? "" : value.trim();
        if (text.isBlank()) {
            return fallback;
        }
        return text.replaceAll("[^A-Za-z0-9._-]", "_");
    }
}
