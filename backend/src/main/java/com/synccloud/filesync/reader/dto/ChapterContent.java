package com.synccloud.filesync.reader.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** G16/G36: BookContent -> ChapterContent；fallback=browser 时前端展示长等待文案。 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ChapterContent {
    private String content;
    private String resourceUrl;
    private String fallback;
}
