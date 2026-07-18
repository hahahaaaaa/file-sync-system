package com.synccloud.filesync.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.client.Cloud115ApiClient;
import com.synccloud.filesync.dto.OfflineUrlSubmitResponse;
import com.synccloud.filesync.entity.OfflineDownloadCache;
import com.synccloud.filesync.entity.SyncHistory;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.OfflineDownloadCacheRepository;
import com.synccloud.filesync.repository.SyncHistoryRepository;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Map;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OfflineDownloadCacheServiceTest {

    @Mock
    private OfflineDownloadCacheRepository cacheRepository;
    @Mock
    private SyncHistoryRepository historyRepository;
    @Mock
    private Cloud115ApiClient client;
    @Mock
    private DirectoryCacheService directoryCacheService;
    @Mock
    private OAuthService oAuthService;
    @Spy
    private ObjectMapper objectMapper = new ObjectMapper();

    @InjectMocks
    private OfflineDownloadCacheService service;

    @Captor
    private ArgumentCaptor<OfflineDownloadCache> cacheCaptor;
    @Captor
    private ArgumentCaptor<SyncHistory> historyCaptor;

    @Test
    void submitUrlsShouldCacheWhenClientThrows() throws Exception {
        when(directoryCacheService.getDirectoryInfo("123")).thenReturn(Map.of("path", "/云下载/电影"));
        when(client.addOfflineTaskUrls("magnet:?xt=urn:btih:aaa", "123"))
                .thenThrow(new BusinessException("配额不足"));
        when(cacheRepository.save(any())).thenAnswer(inv -> {
            OfflineDownloadCache item = inv.getArgument(0);
            item.setId(9L);
            return item;
        });

        OfflineUrlSubmitResponse response = service.submitUrls("magnet:?xt=urn:btih:aaa", "123", true);

        Assertions.assertFalse(response.isState());
        Assertions.assertEquals(1, response.getCachedCount());
        verify(cacheRepository).save(cacheCaptor.capture());
        OfflineDownloadCache cached = cacheCaptor.getValue();
        Assertions.assertEquals("magnet:?xt=urn:btih:aaa", cached.getUrl());
        Assertions.assertEquals("123", cached.getWpPathId());
        Assertions.assertEquals("/云下载/电影", cached.getSavePath());
        Assertions.assertTrue(cached.getLastError().contains("配额不足"));
        verify(historyRepository).save(historyCaptor.capture());
        Assertions.assertEquals(SyncHistory.OperationStatus.FAILED, historyCaptor.getValue().getStatus());
        Assertions.assertEquals(SyncHistory.OperationType.CLOUD_DOWNLOAD, historyCaptor.getValue().getOperationType());
    }

    @Test
    void submitUrlsShouldCacheOnlyFailedItemsFromPartialResponse() throws Exception {
        when(directoryCacheService.getDirectoryInfo("123")).thenReturn(Map.of("path", "/云下载/电影"));
        var partialResponse = objectMapper.readTree("""
                {
                  "state": true,
                  "message": "",
                  "data": [
                    {"state": true, "code": 0, "url": "https://ok.example/a"},
                    {"state": false, "code": 1001, "message": "链接无效", "url": "https://bad.example/b"}
                  ]
                }
                """);
        when(client.addOfflineTaskUrls("https://ok.example/a\nhttps://bad.example/b", "123"))
                .thenReturn(partialResponse);
        when(cacheRepository.save(any())).thenAnswer(inv -> {
            OfflineDownloadCache item = inv.getArgument(0);
            item.setId(10L);
            return item;
        });

        OfflineUrlSubmitResponse response = service.submitUrls("https://ok.example/a\nhttps://bad.example/b", "123", true);

        Assertions.assertFalse(response.isState());
        Assertions.assertEquals(1, response.getSubmittedCount());
        Assertions.assertEquals(1, response.getCachedCount());
        verify(cacheRepository).save(cacheCaptor.capture());
        Assertions.assertEquals("https://bad.example/b", cacheCaptor.getValue().getUrl());
        verify(historyRepository, times(2)).save(historyCaptor.capture());
        Assertions.assertTrue(historyCaptor.getAllValues().stream()
                .anyMatch(h -> h.getStatus() == SyncHistory.OperationStatus.SUCCESS));
        Assertions.assertTrue(historyCaptor.getAllValues().stream()
                .anyMatch(h -> h.getStatus() == SyncHistory.OperationStatus.FAILED));
    }

    @Test
    void submitUrlsShouldNotCacheWhenRetryModeFails() throws Exception {
        when(client.addOfflineTaskUrls("https://bad.example/b", "123"))
                .thenThrow(new BusinessException("接口错误"));

        Assertions.assertThrows(BusinessException.class,
                () -> service.submitUrls("https://bad.example/b", "123", false));

        verify(cacheRepository, never()).save(any());
    }
}
