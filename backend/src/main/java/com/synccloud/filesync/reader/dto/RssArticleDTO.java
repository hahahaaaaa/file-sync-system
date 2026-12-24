package com.synccloud.filesync.reader.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** G33: rss_article 列表/阅读视图。 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RssArticleDTO {
    private Long id;
    private Long sourceId;
    private String sourceName;
    private String articleUrl;
    private String title;
    private String summary;
    private String content;
    private String image;
    private String publishedAt;
    private String createdAt;
}
