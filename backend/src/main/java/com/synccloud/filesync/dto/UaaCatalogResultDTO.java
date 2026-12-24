package com.synccloud.filesync.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/** 保存目录的结果（书 + 章节壳）。 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UaaCatalogResultDTO {
    private Long articleId;
    private String novelId;
    private String title;
    /** 是否本次新建的书目（用包装类型，Jackson 才会序列化成 isNew 而不是 new）。 */
    private Boolean isNew;
    private String fetchMode;
    private int chapterCount;
    private int createdChapters;
    private int updatedChapters;
    private LocalDateTime catalogFetchedAt;
}
