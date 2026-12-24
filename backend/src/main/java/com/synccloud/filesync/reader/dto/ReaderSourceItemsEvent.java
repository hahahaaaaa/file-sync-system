package com.synccloud.filesync.reader.dto;

import java.util.List;

/**
 * 分组并发搜索的增量结果事件：某书源一返回就立刻推给前端，
 * 不必等 200+ 个书源全部跑完才显示。
 */
public record ReaderSourceItemsEvent(Long bookSourceId, String bookSourceName,
                                     String bookSourceGroup, int completed, int total,
                                     int success, int failed, int percent,
                                     List<SearchItem> items) {
}
