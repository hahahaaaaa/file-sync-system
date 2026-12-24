package com.synccloud.filesync.reader.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** G10: crawler_book_source 的书源管理视图（不含规则全文，避免列表过大）。 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BookSourceDTO {
    private Long id;
    private String bookSourceUrl;
    private String name;
    private String bookSourceGroup;
    private String bookSourceType;
    private Boolean enabled;
    private Boolean enabledForReader;
    private String status;
    private String lastError;
    private Long version;
    private String updatedAt;
}
