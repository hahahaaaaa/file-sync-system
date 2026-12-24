package com.synccloud.filesync.reader.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** G16: BookChapter -> ChapterRef 映射结果。 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ChapterRef {
    private String url;
    private String title;
    private Integer index;
    private Boolean isVolume;
    private String bookUrl;
    private String baseUrl;
    private String tag;
    private String resourceUrl;
}
