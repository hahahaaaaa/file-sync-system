package com.synccloud.filesync.dto;

import lombok.Data;

@Data
public class NovelArticleChapterSaveRequest {
    private NovelArticleSaveRequest article;
    private NovelChapterSaveRequest chapter;
}
