package com.synccloud.filesync.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.dto.NovelArticleDetailDTO;
import com.synccloud.filesync.dto.NovelArticleSaveRequest;
import com.synccloud.filesync.dto.NovelImportResultDTO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NovelImportServiceTest {
    @Mock
    private NovelArticleService articleService;

    @Test
    void importTxtShouldParseMetadataAndSplitChapters() {
        String text = """
                我的旧小说

                作者：张三
                分类：玄幻
                标签：热血, 长篇
                原始地址：https://old.example/book/1

                简介：
                这是简介。

                正文：
                第1章 开始
                第一章正文

                第2章 继续
                第二章正文
                """;
        MockMultipartFile file = new MockMultipartFile(
                "files",
                "我的旧小说.txt",
                "text/plain",
                text.getBytes(StandardCharsets.UTF_8));
        ArgumentCaptor<NovelArticleSaveRequest> captor = ArgumentCaptor.forClass(NovelArticleSaveRequest.class);
        when(articleService.saveFromWorker(any(NovelArticleSaveRequest.class))).thenAnswer(invocation -> {
            NovelArticleSaveRequest request = invocation.getArgument(0);
            return NovelArticleDetailDTO.builder()
                    .id(12L)
                    .title(request.getTitle())
                    .build();
        });

        NovelImportResultDTO result = createService().importFiles(List.of(file));

        assertEquals(1, result.getSuccessCount());
        org.mockito.Mockito.verify(articleService).saveFromWorker(captor.capture());
        NovelArticleSaveRequest request = captor.getValue();
        assertEquals("我的旧小说", request.getTitle());
        assertEquals("张三", request.getAuthor());
        assertEquals("玄幻", request.getCategory());
        assertEquals(List.of("热血", "长篇"), request.getTags());
        assertEquals("import", request.getSiteCode());
        assertEquals("https://old.example/book/1", request.getSourceUrl());
        assertEquals("https://old.example/book/1", request.getMetadata().get("originalSourceUrl"));
        assertEquals(2, request.getChapters().size());
        assertEquals("第1章 开始", request.getChapters().get(0).getTitle());
        assertEquals("第一章正文", request.getChapters().get(0).getContentText());
        assertNotNull(request.getSourceId());
    }

    @Test
    void importJsonShouldAcceptSaveRequestArray() {
        String json = """
                [{
                  "siteCode": "legacy",
                  "sourceId": "book-1",
                  "sourceUrl": "https://legacy.example/book/1",
                  "title": "JSON 小说",
                  "contentText": "正文",
                  "chapters": [
                    { "chapterNo": 1, "title": "第一章", "contentText": "章节正文" }
                  ]
                }]
                """;
        MockMultipartFile file = new MockMultipartFile(
                "files",
                "novels.json",
                "application/json",
                json.getBytes(StandardCharsets.UTF_8));
        ArgumentCaptor<NovelArticleSaveRequest> captor = ArgumentCaptor.forClass(NovelArticleSaveRequest.class);
        when(articleService.saveFromWorker(any(NovelArticleSaveRequest.class))).thenAnswer(invocation -> {
            NovelArticleSaveRequest request = invocation.getArgument(0);
            return NovelArticleDetailDTO.builder()
                    .id(21L)
                    .title(request.getTitle())
                    .build();
        });

        NovelImportResultDTO result = createService().importFiles(List.of(file));

        assertEquals(1, result.getSuccessCount());
        org.mockito.Mockito.verify(articleService).saveFromWorker(captor.capture());
        NovelArticleSaveRequest request = captor.getValue();
        assertEquals("legacy", request.getSiteCode());
        assertEquals("book-1", request.getSourceId());
        assertEquals("JSON 小说", request.getTitle());
        assertEquals("第一章", request.getChapters().get(0).getTitle());
        assertNotNull(request.getChapters().get(0).getSourceId());
    }

    private NovelImportService createService() {
        return new NovelImportService(articleService, new ObjectMapper());
    }
}
