package com.synccloud.filesync.dto;

import lombok.Data;

/** 批量重编号：SEQUENTIAL 顺序重排 / TITLE 按标题解析 / OFFSET 整体偏移。 */
@Data
public class NovelChapterRenumberRequest {
    private String mode = "SEQUENTIAL";
    /** SEQUENTIAL 的起始章号，默认 1。 */
    private Integer start = 1;
    /** OFFSET 的增量，可为负。 */
    private Integer delta = 0;
}
