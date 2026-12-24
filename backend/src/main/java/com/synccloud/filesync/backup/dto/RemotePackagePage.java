package com.synccloud.filesync.backup.dto;

import java.util.List;

/**
 * 远端列表分页响应：total 不可数时为 -1，由 hasMore 驱动翻页。
 */
public record RemotePackagePage(
        List<RemotePackage> items,
        int page,
        int size,
        long total,
        String nextMarker,
        boolean hasMore) {
}
