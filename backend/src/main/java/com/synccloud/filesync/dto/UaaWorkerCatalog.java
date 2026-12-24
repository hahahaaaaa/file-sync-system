package com.synccloud.filesync.dto;

import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.ArrayList;
import java.util.List;

/** worker /internal/uaa/catalog 返回的目录。 */
@Data
@NoArgsConstructor
public class UaaWorkerCatalog {
    private String novelId;
    private String title;
    private String author;
    private String intro;
    private String coverUrl;
    private String category;
    private String status;
    private Double pornRate;
    /** UAA 标注的全本字数，仅作为展示参考，不写入 novel_article.word_count。 */
    private Integer declaredWordCount;
    private List<Chapter> chapters = new ArrayList<>();

    @Data
    @NoArgsConstructor
    public static class Chapter {
        private String chapterId;
        private String title;
        private Integer chapterNo;
    }
}
