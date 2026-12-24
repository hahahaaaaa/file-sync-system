package com.synccloud.filesync.reader.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** G33: rss_source 管理视图。 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RssSourceDTO {
    private Long id;
    private String sourceUrl;
    private String name;
    private String sourceJson;
    private Boolean enabled;
    private String lastError;
    private Long articleCount;
    private String createdAt;
    private String updatedAt;
}
