package com.synccloud.filesync.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 阅读页目录轮询用的极简状态行：只回章节 id 与缓存状态，避免整份目录反复传输。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class NovelChapterStateDTO {
    private Long id;
    private Integer chapterNo;
    private String contentState;
    private Long wordCount;
}
