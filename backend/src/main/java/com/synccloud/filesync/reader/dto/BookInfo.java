package com.synccloud.filesync.reader.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** G16: Book -> BookInfo 映射结果；origin 恒为 bookSourceUrl。 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BookInfo {
    private String bookUrl;
    private String tocUrl;
    private String origin;
    private String originName;
    private String name;
    private String author;
    private String kind;
    private String coverUrl;
    private String intro;
    private String wordCount;
    private String latestChapterTitle;
    private Integer type;
    private Integer totalChapterNum;
}
