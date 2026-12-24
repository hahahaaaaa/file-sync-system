package com.synccloud.filesync.service;

import com.synccloud.filesync.dto.EmbyItemDTO;
import com.synccloud.filesync.entity.EmbyAccount;
import com.synccloud.filesync.entity.EmbyHistory;
import com.synccloud.filesync.repository.EmbyHistoryRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Lazy;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import java.util.List;

import java.util.concurrent.Executor;

@Slf4j
@Service
public class EmbyScrapeQueueService {
    private final EmbyAccountService embyAccountService;
    private final EmbyHistoryRepository embyHistoryRepository;
    private final Executor embyTaskExecutor;
    private EmbyToolsService embyToolsService;

    @Autowired
    public EmbyScrapeQueueService(EmbyAccountService embyAccountService,
                                   EmbyHistoryRepository embyHistoryRepository,
                                   @Qualifier("embyTaskExecutor") Executor embyTaskExecutor,
                                   @Lazy EmbyToolsService embyToolsService) {
        this.embyAccountService = embyAccountService;
        this.embyHistoryRepository = embyHistoryRepository;
        this.embyTaskExecutor = embyTaskExecutor;
        this.embyToolsService = embyToolsService;
    }

    public EmbyHistory enqueue(Long embyAccountId,
                               String serverUrl,
                               String apiKey,
                               String userId,
                               String itemId,
                               String searchTerm,
                               Integer resultIndex,
                               String operator) {
        log.info("刮削任务入队: embyAccountId={}, itemId={}, searchTerm={}, operator={}", embyAccountId, itemId, searchTerm, operator);
        EmbyHistory h = embyHistoryRepository.save(EmbyHistory.builder()
                .embyAccountId(embyAccountId)
                .operationType(EmbyHistory.OperationType.EMBY_SCRAPE_APPLY)
                .status(EmbyHistory.OperationStatus.QUEUED)
                .fileName(itemId)
                .localPath(null)
                .durationMs(null)
                .operator(operator)
                .errorMessage("searchTerm=" + (searchTerm == null ? "" : searchTerm))
                .build());
        
        embyTaskExecutor.execute(() -> 
            runScrapeLogic(h.getId(), embyAccountId, serverUrl, apiKey, userId, itemId, searchTerm, resultIndex, operator)
        );
        return h;
    }

    public List<EmbyHistory> listRecent(Long embyAccountId, int limit) {
        return listRecentPage(embyAccountId, 0, limit).getContent();
    }

    public Page<EmbyHistory> listRecentPage(Long embyAccountId, int page, int size) {
        int p = Math.max(0, page);
        int s = Math.max(1, Math.min(200, size));
        return embyHistoryRepository.findByEmbyAccountIdAndOperationTypeOrderByOperationTimeDesc(
                embyAccountId,
                EmbyHistory.OperationType.EMBY_SCRAPE_APPLY,
                PageRequest.of(p, s)
        );
    }

    // Removed @Async since we are manually executing it
    public void runScrapeLogic(Long historyId,
                         Long embyAccountId,
                         String serverUrl,
                         String apiKey,
                         String userId,
                         String itemId,
                         String searchTerm,
                         Integer resultIndex,
                         String operator) {
        long startMs = System.currentTimeMillis();
        try {
            update(historyId, EmbyHistory.OperationStatus.RUNNING, null, null, null, null);
            if (embyAccountId != null) {
                try {
                    EmbyAccount acc = embyAccountService.getById(embyAccountId);
                    if (acc != null && "OFFLINE".equalsIgnoreCase(acc.getStatus())) {
                        update(historyId, EmbyHistory.OperationStatus.SKIPPED, itemId, null, System.currentTimeMillis() - startMs, "Emby账号离线/不可用，跳过本次刮削");
                        return;
                    }
                } catch (Exception ignored) {
                }
            }
            EmbyItemDTO item = embyToolsService.scrapeWithSearchTerm(serverUrl, apiKey, userId, itemId, searchTerm, resultIndex);
            String name = item != null && item.getName() != null ? item.getName() : itemId;
            String path = item != null ? item.getPath() : null;
            update(historyId, EmbyHistory.OperationStatus.SUCCESS, name, path, System.currentTimeMillis() - startMs, "searchTerm=" + (searchTerm == null ? "" : searchTerm));
        } catch (Exception e) {
            String detail = "searchTerm=" + (searchTerm == null ? "" : searchTerm) + " | " + (e.getMessage() == null ? "" : e.getMessage());
            update(historyId, EmbyHistory.OperationStatus.FAILED, itemId, null, System.currentTimeMillis() - startMs, detail);
            log.error("指定名称刮削失败: historyId={}, itemId={}", historyId, itemId, e);
        }
    }

    private void update(Long historyId,
                        EmbyHistory.OperationStatus status,
                        String fileName,
                        String localPath,
                        Long durationMs,
                        String errorMessage) {
        EmbyHistory h = embyHistoryRepository.findById(historyId).orElse(null);
        if (h == null) return;
        if (status != null) h.setStatus(status);
        if (fileName != null) h.setFileName(fileName);
        if (localPath != null) h.setLocalPath(localPath);
        if (durationMs != null) h.setDurationMs(durationMs);
        if (errorMessage != null) h.setErrorMessage(errorMessage);
        embyHistoryRepository.save(h);
    }
}
