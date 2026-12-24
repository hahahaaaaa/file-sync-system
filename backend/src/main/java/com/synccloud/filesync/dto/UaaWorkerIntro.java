package com.synccloud.filesync.dto;

import lombok.Data;
import lombok.NoArgsConstructor;

/** worker /internal/uaa/intro 返回的书目简介（封面与肉量的唯一可信来源）。 */
@Data
@NoArgsConstructor
public class UaaWorkerIntro {
    private String novelId;
    private String title;
    private String author;
    private String coverUrl;
    private String category;
    private String status;
    private Double pornRate;
    private Integer declaredWordCount;
}
