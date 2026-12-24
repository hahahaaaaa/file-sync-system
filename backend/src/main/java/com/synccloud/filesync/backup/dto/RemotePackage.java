package com.synccloud.filesync.backup.dto;

/**
 * 远端备份包列表项（分页）。
 *
 * @param status AVAILABLE / UNREADABLE：包体无法识别时仍可下载，但不可直接恢复
 */
public record RemotePackage(
        String key,
        String fileName,
        Long size,
        String sizeHuman,
        String lastModified,
        String provider,
        String accountRef,
        String accountName,
        String format,
        Integer version,
        String contentHash,
        String category,
        String status) {
}
