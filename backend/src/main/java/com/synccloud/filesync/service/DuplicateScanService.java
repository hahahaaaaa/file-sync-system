package com.synccloud.filesync.service;

import com.synccloud.filesync.dto.DuplicateProgressDTO;
import com.synccloud.filesync.service.duplicate.DuplicateScanOrchestrator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 重复文件扫描服务（已拆分为细粒度服务，此类保留为兼容门面）
 *
 * @deprecated 请直接使用 {@link com.synccloud.filesync.service.duplicate.DuplicateScanOrchestrator}
 */
@Slf4j
@Service
@RequiredArgsConstructor
@Deprecated
public class DuplicateScanService {

    private final DuplicateScanOrchestrator orchestrator;

    public boolean isScanning() {
        return orchestrator.isScanning();
    }

    public DuplicateProgressDTO getProgress() {
        return orchestrator.getProgress();
    }

    public void requestStop() {
        orchestrator.requestStop();
    }

    public void resetStop() {
        orchestrator.resetStop();
    }

    public void broadcastProgress() {
        orchestrator.broadcastProgress();
    }

    public void scanDuplicatesAsync(List<String> cloudDirectories, List<String> localDirectories) {
        orchestrator.scanDuplicatesAsync(cloudDirectories, localDirectories);
    }

    public void scanDuplicatesAsync(List<String> cloudDirectories, List<String> localDirectories, Long taskId) {
        orchestrator.scanDuplicatesAsync(cloudDirectories, localDirectories, taskId);
    }
}
