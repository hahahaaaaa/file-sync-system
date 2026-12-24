package com.synccloud.filesync.reader.dto;

import java.util.List;

/**
 * 按书源分组并发搜索的聚合结果。
 *
 * <p>items 是扁平 merged 列表，供前端直接渲染；groups 保留按分组分桶，
 * 便于展示「哪个分组命中了多少本」。errors 逐源记录失败原因，
 * 单个书源失败不影响整批返回。</p>
 */
public record ReaderGroupSearchResult(
        String keyword,
        int page,
        long elapsedMs,
        int totalSources,
        int successSources,
        int failedSources,
        List<SearchItem> items,
        List<GroupBucket> groups,
        List<SourceError> errors
) {
    public record GroupBucket(String name, String label, int sourceCount, int itemCount,
                              List<SearchItem> items) {
    }

    public record SourceError(Long bookSourceId, String bookSourceName, String bookSourceGroup,
                              String errorCode, String message) {
    }
}
