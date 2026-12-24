package com.synccloud.filesync.reader.dto;

import lombok.Data;

/**
 * 自有在线书架（novel_online_shelf）的请求 / 结果模型。
 * 书架只记录来源，正文一律按需；加入小说库后才生成 article_id 供阅读器打开。
 */
public final class ReaderOnlineShelfDTO {

    private ReaderOnlineShelfDTO() {
    }

    @Data
    public static class AddRequest {
        private String bookUrl;
        private Long bookSourceId;
        /** 书源 URL，用于详情定位；为空时取书源记录的 bookSourceUrl。 */
        private String origin;
        private String name;
        private String author;
        private String coverUrl;
        private String intro;
        private String groupName;
        /** true 时同时拉取目录并在小说库建书，返回 articleId 供阅读器跳转。 */
        private boolean addToLibrary = false;
    }

    public record ShelfItem(Long id, Long bookSourceId, String bookSourceName, String bookUrl,
                            String name, String author, String coverUrl, Long articleId,
                            String groupName, Integer sortOrder, String createdAt) {
    }

    public record AddResult(Long shelfId, Long articleId, String title, int chapterCount,
                            boolean createdArticle, String message) {
    }

    @Data
    public static class RemoveRequest {
        private Long id;
        private String bookUrl;
        private Long bookSourceId;
    }

    public record RemoveResult(int deleted) {
    }
}
