package com.synccloud.filesync.service;

import com.synccloud.filesync.dto.*;
import com.synccloud.filesync.service.emby.EmbyDuplicateService;
import com.synccloud.filesync.service.emby.EmbyLibraryService;
import com.synccloud.filesync.service.emby.EmbyRefreshService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Emby 工具服务（门面）
 * 已拆分为 emby 子包中的专项服务，此类保留以兼容现有调用方。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EmbyToolsService {

    private final EmbyLibraryService embyLibraryService;
    private final EmbyRefreshService embyRefreshService;
    private final EmbyDuplicateService embyDuplicateService;

    public List<EmbyUserDTO> listUsers(String serverUrl, String apiKey) throws Exception {
        return embyLibraryService.listUsers(serverUrl, apiKey);
    }

    public List<EmbyLibraryDTO> listLibraries(String serverUrl, String apiKey, String userId) throws Exception {
        return embyLibraryService.listLibraries(serverUrl, apiKey, userId);
    }

    public void refresh(String serverUrl, String apiKey, String mode, List<String> libraryIds) throws Exception {
        embyRefreshService.refresh(serverUrl, apiKey, mode, libraryIds);
    }

    public Page<EmbyDuplicateGroupDTO> findDuplicates(String serverUrl,
                                                      String apiKey,
                                                      String userId,
                                                      String libraryId,
                                                      String includeItemTypes,
                                                      String excludePathContains,
                                                      int page,
                                                      int size) throws Exception {
        return embyDuplicateService.findDuplicates(serverUrl, apiKey, userId, libraryId, includeItemTypes, excludePathContains, page, size);
    }

    public Page<EmbyNamePathCheckDTO> checkNameInPath(String serverUrl,
                                                      String apiKey,
                                                      String userId,
                                                      String libraryId,
                                                      String includeItemTypes,
                                                      String excludePathContains,
                                                      Boolean onlyMismatch,
                                                      int page,
                                                      int size) throws Exception {
        return embyLibraryService.checkNameInPath(serverUrl, apiKey, userId, libraryId, includeItemTypes, excludePathContains, onlyMismatch, page, size);
    }

    public byte[] exportNamePathCheckCsv(String serverUrl,
                                         String apiKey,
                                         String userId,
                                         String libraryId,
                                         String includeItemTypes,
                                         String excludePathContains,
                                         Boolean onlyMismatch) throws Exception {
        return embyLibraryService.exportNamePathCheckCsv(serverUrl, apiKey, userId, libraryId, includeItemTypes, excludePathContains, onlyMismatch);
    }

    public int deleteItems(String serverUrl, String apiKey, List<String> itemIds) throws Exception {
        return embyLibraryService.deleteItems(serverUrl, apiKey, itemIds);
    }

    public EmbyItemDTO scrapeWithSearchTerm(String serverUrl,
                                           String apiKey,
                                           String userId,
                                           String itemId,
                                           String searchTerm,
                                           Integer resultIndex) throws Exception {
        return embyLibraryService.scrapeWithSearchTerm(serverUrl, apiKey, userId, itemId, searchTerm, resultIndex);
    }

    public Page<EmbyUnscrapedItemVO> getUnscrapedItems(String serverUrl,
                                                        String apiKey,
                                                        String userId,
                                                        String libraryId,
                                                        List<String> conditions,
                                                        int page,
                                                        int pageSize) throws Exception {
        return embyLibraryService.getUnscrapedItems(serverUrl, apiKey, userId, libraryId, conditions, page, pageSize);
    }

    public List<Long> batchScrape(Long embyAccountId,
                                    String serverUrl,
                                    String apiKey,
                                    String userId,
                                    List<EmbyBatchScrapeRequestDTO.ScrapeItem> items,
                                    String operator) {
        return embyLibraryService.batchScrape(embyAccountId, serverUrl, apiKey, userId, items, operator);
    }

    public int getBatchScrapeSkippedCount(List<EmbyBatchScrapeRequestDTO.ScrapeItem> items) {
        return embyLibraryService.getBatchScrapeSkippedCount(items);
    }

    public String startUnscrapedScan(String serverUrl, String apiKey, String userId,
                                      String libraryId, List<String> conditions) {
        return embyLibraryService.startUnscrapedScan(serverUrl, apiKey, userId, libraryId, conditions);
    }

    public CompletableFuture<List<EmbyUnscrapedItemVO>> getScanResult(String taskId) {
        return embyLibraryService.getScanResult(taskId);
    }
}
