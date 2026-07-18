package com.synccloud.filesync.service;

import com.synccloud.filesync.entity.EmbyAccount;
import com.synccloud.filesync.entity.EmbyLibraryMapping;
import com.synccloud.filesync.repository.EmbyLibraryMappingRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.*;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.util.*;

@Service
@Slf4j
@RequiredArgsConstructor
public class EmbyAutoRefreshService {
    private final EmbyLibraryMappingRepository mappingRepository;
    private final LogStreamService logStreamService;
    private final EmbyAccountService embyAccountService;
    private final RestTemplate restTemplate = new RestTemplate();

    public void refreshLibrary(Long embyAccountId, String libraryId, String apiKey) {
        try {
            EmbyAccount embyAccount = getEmbyAccount(embyAccountId);
            if (embyAccount == null) {
                log.warn("Emby账户不存在: {}", embyAccountId);
                return;
            }

            String url = embyAccount.getServerUrl() + "/Library/Refresh?api_key=" + apiKey;
            if (libraryId != null && !libraryId.isEmpty()) {
                url += "&itemId=" + libraryId;
            }

            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            HttpEntity<Void> request = new HttpEntity<>(headers);

            ResponseEntity<String> response = restTemplate.postForEntity(url, request, String.class);
            
            if (response.getStatusCode().is2xxSuccessful()) {
                logStreamService.info("EmbyRefreshService", "Emby媒体库刷新成功",
                        Map.of("embyAccountId", embyAccountId, "libraryId", libraryId));
            } else {
                logStreamService.warn("EmbyRefreshService", "Emby媒体库刷新失败",
                        Map.of("embyAccountId", embyAccountId, "libraryId", libraryId, "status", response.getStatusCode()));
            }
        } catch (Exception e) {
            logStreamService.error("EmbyRefreshService", "Emby媒体库刷新异常: " + e.getMessage(),
                    e.getStackTrace() != null && e.getStackTrace().length > 0 ? 
                            Arrays.toString(Arrays.copyOf(e.getStackTrace(), 3)) : null);
        }
    }

    public void onTorrentCompleted(Long qbAccountId, String torrentHash, String savePath, String category) {
        List<EmbyLibraryMapping> mappings = mappingRepository.findByQbittorrentAccountIdAndAutoRefreshTrue(qbAccountId);
        
        for (EmbyLibraryMapping mapping : mappings) {
            if (mapping.getQbCategory() != null && !mapping.getQbCategory().isBlank()) {
                if (category == null || !mapping.getQbCategory().trim().equals(category.trim())) {
                    continue;
                }
                refreshLibrary(mapping.getEmbyAccountId(), mapping.getLibraryId(), getApiKey(mapping));
                logStreamService.info("EmbyRefreshService", "种子完成后自动刷新媒体库",
                        Map.of("qbAccountId", qbAccountId, "torrentHash", torrentHash,
                                "libraryId", mapping.getLibraryId(), "category", category));
                continue;
            }
            if (savePath != null && mapping.getDownloadPath() != null && savePath.startsWith(mapping.getDownloadPath())) {
                refreshLibrary(mapping.getEmbyAccountId(), mapping.getLibraryId(), getApiKey(mapping));
                logStreamService.info("EmbyRefreshService", "种子完成后自动刷新媒体库",
                        Map.of("qbAccountId", qbAccountId, "torrentHash", torrentHash, 
                                "libraryId", mapping.getLibraryId()));
            }
        }
    }

    private EmbyAccount getEmbyAccount(Long embyAccountId) {
        if (embyAccountId == null) return null;
        try {
            return embyAccountService.getById(embyAccountId);
        } catch (Exception e) {
            return null;
        }
    }

    private String getApiKey(EmbyLibraryMapping mapping) {
        if (mapping == null || mapping.getEmbyAccountId() == null) return null;
        EmbyAccount a = getEmbyAccount(mapping.getEmbyAccountId());
        if (a == null) return null;
        return embyAccountService.resolveApiKey(a);
    }

    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> getLibraries(Long embyAccountId) {
        try {
            EmbyAccount embyAccount = getEmbyAccount(embyAccountId);
            if (embyAccount == null) return Collections.emptyList();

            String url = embyAccount.getServerUrl() + "/Library/VirtualFolders?api_key=" + embyAccount.getApiKey();
            ResponseEntity<List> response = restTemplate.getForEntity(url, List.class);
            
            if (response.getStatusCode().is2xxSuccessful() && response.getBody() != null) {
                return response.getBody();
            }
        } catch (Exception e) {
            log.error("获取Emby媒体库列表失败: {}", e.getMessage());
        }
        return Collections.emptyList();
    }
}
