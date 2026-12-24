package com.synccloud.filesync.dto;

import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.ArrayList;
import java.util.List;

/** worker /internal/uaa/chapter 返回的单章正文。 */
@Data
@NoArgsConstructor
public class UaaWorkerChapterContent {
    private String novelId;
    private String chapterId;
    private String title;
    private Integer chapterNo;
    private Double pornRate;
    private Integer wordCount;
    /** 正文按段落返回；空数组表示 worker 判定为占位内容（不会走到这里，占位会返回 422）。 */
    private List<String> lines = new ArrayList<>();
    private List<NovelChapterImagePayload> images = new ArrayList<>();
}
