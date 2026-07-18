package com.synccloud.filesync.service;

import com.synccloud.filesync.entity.EmbyHistory;
import com.synccloud.filesync.repository.EmbyHistoryRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@RequiredArgsConstructor
public class EmbyHistoryService {
    private final EmbyHistoryRepository repository;

    public void success(Long embyAccountId,
                        EmbyHistory.OperationType type,
                        String fileName,
                        String localPath,
                        Long durationMs,
                        String operator,
                        String detail) {
        log.info("Emby操作成功: type={}, fileName={}, accountId={}, operator={}", type, fileName, embyAccountId, operator);
        repository.save(EmbyHistory.builder()
                .embyAccountId(embyAccountId)
                .operationType(type)
                .status(EmbyHistory.OperationStatus.SUCCESS)
                .fileName(fileName)
                .localPath(localPath)
                .durationMs(durationMs)
                .operator(operator)
                .errorMessage(detail)
                .build());
    }

    public void failed(Long embyAccountId,
                       EmbyHistory.OperationType type,
                       String fileName,
                       String localPath,
                       Long durationMs,
                       String operator,
                       String errorMessage) {
        log.warn("Emby操作失败: type={}, fileName={}, accountId={}, operator={}, error={}", type, fileName, embyAccountId, operator, errorMessage);
        repository.save(EmbyHistory.builder()
                .embyAccountId(embyAccountId)
                .operationType(type)
                .status(EmbyHistory.OperationStatus.FAILED)
                .fileName(fileName)
                .localPath(localPath)
                .durationMs(durationMs)
                .operator(operator)
                .errorMessage(errorMessage)
                .build());
    }
}

