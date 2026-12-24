package com.synccloud.filesync.reader.service;

import com.synccloud.filesync.entity.NovelArticle;
import com.synccloud.filesync.reader.dto.BookInfo;
import com.synccloud.filesync.reader.dto.ChapterContent;
import com.synccloud.filesync.reader.dto.ChapterRef;
import com.synccloud.filesync.reader.dto.SearchItem;

import java.util.List;

/**
 * A14/G15: 在线阅读服务五方法。实现自报分派，与书源启用开关正交；
 * 调试能力另立 BookSourceDebugService，不进本接口。
 */
public interface OnlineReadService {

    /** 书源书且该书源 enabled=true 时返回 true；UAA/sis001/Pixiv 一律 false。 */
    boolean supports(NovelArticle article);

    List<SearchItem> search(String keyword, int page, Long bookSourceId);

    BookInfo getBookInfo(String bookUrl, String origin);

    List<ChapterRef> getChapterList(String bookUrl);

    ChapterContent getChapterContent(String chapterUrl, Long bookSourceId);
}
