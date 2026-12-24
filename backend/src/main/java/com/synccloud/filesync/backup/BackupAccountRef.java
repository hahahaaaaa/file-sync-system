package com.synccloud.filesync.backup;

import com.synccloud.filesync.exception.BusinessException;

/**
 * 统一云账户引用：备份目标下拉的唯一定位值，不含任何凭证。
 *
 * <p>编码形式（落库 backup_schedule_config.account_ref）：
 * <ul>
 *   <li>{@code oauth:CLOUD115:115abc} —— oauth_token.accountId（115 用）</li>
 *   <li>{@code oauth:BAIDU_PAN:7} —— oauth_token.id（百度用）</li>
 *   <li>{@code cloud:42} —— cloud_account.id（OSS / COS / S3 / WebDAV）</li>
 * </ul>
 */
public record BackupAccountRef(
        String source,
        String provider,
        String accountRef,
        String displayName,
        Boolean enabled,
        String maskedTarget) {

    public static final String SOURCE_OAUTH = "OAUTH_TOKEN";
    public static final String SOURCE_CLOUD = "CLOUD_ACCOUNT";

    public String encode() {
        return SOURCE_OAUTH.equals(source)
                ? "oauth:" + provider + ":" + accountRef
                : "cloud:" + accountRef;
    }

    /** 解析账户引用；旧接口只传 cloud_account id 时按 cloud 处理，保证向后兼容。 */
    public static BackupAccountRef decode(String encoded) {
        if (encoded == null || encoded.isBlank()) {
            throw new BusinessException("请选择备份目标云账户");
        }
        String value = encoded.trim();
        String[] parts = value.split(":", 3);
        if ("oauth".equalsIgnoreCase(parts[0])) {
            if (parts.length < 3 || parts[2].isBlank()) {
                throw new BusinessException("云账户引用不合法: " + encoded);
            }
            return new BackupAccountRef(SOURCE_OAUTH, parts[1], parts[2], null, Boolean.TRUE, null);
        }
        if ("cloud".equalsIgnoreCase(parts[0])) {
            if (parts.length < 2 || parts[1].isBlank()) {
                throw new BusinessException("云账户引用不合法: " + encoded);
            }
            return new BackupAccountRef(SOURCE_CLOUD, null, parts[1], null, Boolean.TRUE, null);
        }
        return new BackupAccountRef(SOURCE_CLOUD, null, value, null, Boolean.TRUE, null);
    }
}
