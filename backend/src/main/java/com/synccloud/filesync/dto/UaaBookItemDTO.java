package com.synccloud.filesync.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** UAA 书库单条（在线书架列表项）。 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UaaBookItemDTO {
    /** UAA novelId（19 位数字，必须用字符串）。 */
    private String novelId;
    private String title;
    private String author;
    private String category;
    private String coverUrl;
    private String intro;
    private Double pornRate;
    private String latestChapter;
    private Boolean finished;
    /** 已经入库时的小说库 id；未入库为 null。 */
    private Long articleId;
    /** 已入库时的抓取模式：CRAWL / LAZY。 */
    private String fetchMode;
}
