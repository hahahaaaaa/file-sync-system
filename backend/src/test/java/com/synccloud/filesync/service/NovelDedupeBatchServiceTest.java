package com.synccloud.filesync.service;

import com.synccloud.filesync.entity.NovelArticle;
import com.synccloud.filesync.repository.NovelArticleRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.when;

/**
 * 存量整改批量执行（§B4.5）：L2 先于 L1，单组失败不影响其它组。
 */
@ExtendWith(MockitoExtension.class)
class NovelDedupeBatchServiceTest {
    @Mock
    private NovelDedupeService dedupeService;
    @Mock
    private NovelArticleRepository articleRepository;

    private NovelDedupeBatchService service;

    @BeforeEach
    void setUp() {
        service = new NovelDedupeBatchService(dedupeService, articleRepository);
    }

    private NovelDedupeService.MergeResult result(String bookKey) {
        return new NovelDedupeService.MergeResult(1L, 2L, bookKey, 3, 1, 0, true,
                List.of(), false, null, 0, 0);
    }

    @Test
    void reviewedBatchShouldIsolateStalePreviewAndNotRetryUnchecked() {
        when(dedupeService.mergeReviewed("changed", "v1")).thenThrow(new IllegalStateException("重新预览"));
        when(dedupeService.mergeReviewed("current", "v2")).thenReturn(List.of(result("current")));
        var report = service.batch(List.of("changed", "current"), 2, false,
                Map.of("changed", "v1", "current", "v2"));
        assertEquals(1, report.get("failed"));
        assertEquals(1, report.get("succeeded"));
        assertEquals(3, report.get("chaptersMoved"));
        org.mockito.Mockito.verifyNoMoreInteractions(dedupeService);
    }

    @Test
    void batchShouldIsolateFailedGroup() {
        when(dedupeService.mergeGroupNewTx("a\u001fu", true)).thenReturn(List.of(result("a\u001fu")));
        when(dedupeService.mergeGroupNewTx("b\u001fu", true)).thenThrow(new IllegalStateException("boom"));

        Map<String, Object> report = service.batch(List.of("a\u001fu", "b\u001fu"), 10, true);

        assertEquals(2, report.get("requested"));
        assertEquals(1, report.get("succeeded"));
        assertEquals(1, report.get("failed"));
        assertEquals(3, report.get("chaptersMoved"));
        assertTrue(report.containsKey("warning"));
    }

    @Test
    void batchShouldProcessSameSiteGroupsFirst() {
        when(articleRepository.findDuplicateBookKeys()).thenReturn(List.of("cross\u001fu", "same\u001fu"));
        when(dedupeService.isIgnored("cross\u001fu")).thenReturn(false);
        when(dedupeService.isIgnored("same\u001fu")).thenReturn(false);
        when(articleRepository.findByBookKeyOrderByIdAsc("cross\u001fu")).thenReturn(List.of(
                NovelArticle.builder().id(1L).siteCode("uaa").build(),
                NovelArticle.builder().id(2L).siteCode("sis001").build()));
        when(articleRepository.findByBookKeyOrderByIdAsc("same\u001fu")).thenReturn(List.of(
                NovelArticle.builder().id(3L).siteCode("sis001").build(),
                NovelArticle.builder().id(4L).siteCode("sis001").build()));
        when(dedupeService.mergeGroupNewTx(eq("same\u001fu"), anyBoolean())).thenReturn(List.of(result("same\u001fu")));
        when(dedupeService.mergeGroupNewTx(eq("cross\u001fu"), anyBoolean())).thenReturn(List.of(result("cross\u001fu")));

        service.batch(List.of(), 10, true);

        InOrder order = inOrder(dedupeService);
        order.verify(dedupeService).mergeGroupNewTx(eq("same\u001fu"), anyBoolean());
        order.verify(dedupeService).mergeGroupNewTx(eq("cross\u001fu"), anyBoolean());
    }

    @Test
    void batchShouldSkipWhitelistedGroups() {
        when(articleRepository.findDuplicateBookKeys()).thenReturn(List.of("ignored\u001fu"));
        when(dedupeService.isIgnored("ignored\u001fu")).thenReturn(true);

        Map<String, Object> report = service.batch(List.of(), 10, true);

        assertEquals(0, report.get("requested"));
    }
}
