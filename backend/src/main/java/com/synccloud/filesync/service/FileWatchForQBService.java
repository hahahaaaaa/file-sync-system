package com.synccloud.filesync.service;

import com.synccloud.filesync.client.QBittorrentApiClient;
import com.synccloud.filesync.entity.EmbyLibraryMapping;
import com.synccloud.filesync.entity.QBittorrentAccount;
import com.synccloud.filesync.repository.EmbyLibraryMappingRepository;
import com.synccloud.filesync.repository.QBittorrentAccountRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

@Service
@Slf4j
@RequiredArgsConstructor
public class FileWatchForQBService {
    private final EmbyLibraryMappingRepository mappingRepository;
    private final QBittorrentAccountRepository qbAccountRepository;
    private final LogStreamService logStreamService;
    private final Map<Long, WatchService> watchServices = new ConcurrentHashMap<>();
    private final Map<String, String> torrentPathMap = new ConcurrentHashMap<>();
    private final Map<Long, QBittorrentApiClient> clientCache = new ConcurrentHashMap<>();

    public void startWatching(Long qbAccountId) {
        if (qbAccountId != null && watchServices.containsKey(qbAccountId)) {
            return;
        }
        List<EmbyLibraryMapping> mappings = mappingRepository.findByQbittorrentAccountIdAndSyncDeleteTrue(qbAccountId);
        if (mappings.isEmpty()) {
            return;
        }

        QBittorrentAccount account = qbAccountRepository.findById(qbAccountId).orElse(null);
        if (account == null) return;

        try {
            WatchService watchService = FileSystems.getDefault().newWatchService();
            Set<String> watchedPaths = new HashSet<>();

            for (EmbyLibraryMapping mapping : mappings) {
                String downloadPath = mapping.getDownloadPath();
                if (downloadPath != null && !downloadPath.isEmpty() && !watchedPaths.contains(downloadPath)) {
                    Path path = Paths.get(downloadPath);
                    if (Files.exists(path)) {
                        path.register(watchService, 
                                StandardWatchEventKinds.ENTRY_DELETE,
                                StandardWatchEventKinds.ENTRY_MODIFY);
                        watchedPaths.add(downloadPath);
                        logStreamService.info("FileWatchForQBService", "开始监控目录",
                                Map.of("accountId", qbAccountId, "path", downloadPath));
                    }
                }
            }

            if (!watchedPaths.isEmpty()) {
                watchServices.put(qbAccountId, watchService);
            }
        } catch (IOException e) {
            logStreamService.error("FileWatchForQBService", "启动文件监控失败: " + e.getMessage(),
                    e.getStackTrace() != null && e.getStackTrace().length > 0 ?
                            Arrays.toString(Arrays.copyOf(e.getStackTrace(), 3)) : null);
        }
    }

    public void stopWatching(Long qbAccountId) {
        WatchService watchService = watchServices.remove(qbAccountId);
        if (watchService != null) {
            try {
                watchService.close();
                logStreamService.info("FileWatchForQBService", "停止文件监控",
                        Map.of("accountId", qbAccountId));
            } catch (IOException e) {
                log.warn("关闭文件监控失败: {}", e.getMessage());
            }
        }
    }

    public void updateTorrentPathMap(Long qbAccountId, String torrentHash, String contentPath) {
        torrentPathMap.put(qbAccountId + ":" + torrentHash, contentPath);
    }

    @Scheduled(fixedRate = 5000)
    public void checkFileEvents() {
        for (Map.Entry<Long, WatchService> entry : watchServices.entrySet()) {
            Long qbAccountId = entry.getKey();
            WatchService watchService = entry.getValue();

            try {
                WatchKey key = watchService.poll();
                if (key == null) continue;

                for (WatchEvent<?> event : key.pollEvents()) {
                    if (event.kind() == StandardWatchEventKinds.ENTRY_DELETE) {
                        handleFileDelete(qbAccountId, event.context().toString());
                    }
                }
                key.reset();
            } catch (Exception e) {
                log.warn("检查文件事件失败: {}", e.getMessage());
            }
        }
    }

    private void handleFileDelete(Long qbAccountId, String deletedFileName) {
        for (Map.Entry<String, String> entry : torrentPathMap.entrySet()) {
            String key = entry.getKey();
            String contentPath = entry.getValue();

            if (key.startsWith(qbAccountId + ":") && contentPath != null) {
                if (contentPath.endsWith(deletedFileName) || 
                    contentPath.contains(deletedFileName)) {
                    String torrentHash = key.substring(key.indexOf(":") + 1);
                    deleteTorrentAndFiles(qbAccountId, torrentHash);
                    torrentPathMap.remove(key);
                    break;
                }
            }
        }
    }

    private void deleteTorrentAndFiles(Long qbAccountId, String torrentHash) {
        QBittorrentApiClient client = getAuthenticatedClient(qbAccountId);
        if (client == null) return;
        boolean success = client.deleteTorrent(torrentHash, true);
        logStreamService.info("FileWatchForQBService", "检测到文件删除，同步删除BT任务",
                Map.of("accountId", qbAccountId, "torrentHash", torrentHash, "success", success));
    }

    public void syncTorrentPaths(Long qbAccountId) {
        QBittorrentApiClient client = getAuthenticatedClient(qbAccountId);
        if (client == null) return;
        List<QBittorrentApiClient.TorrentInfo> torrents = client.getTorrents();
        for (QBittorrentApiClient.TorrentInfo torrent : torrents) {
            if (torrent.getContentPath() != null) {
                updateTorrentPathMap(qbAccountId, torrent.getHash(), torrent.getContentPath());
            }
        }
    }

    private QBittorrentApiClient getAuthenticatedClient(Long qbAccountId) {
        QBittorrentAccount account = qbAccountRepository.findById(qbAccountId).orElse(null);
        if (account == null || !Boolean.TRUE.equals(account.getEnabled())) return null;
        QBittorrentApiClient client = clientCache.computeIfAbsent(qbAccountId, id -> new QBittorrentApiClient(account));
        if (!client.login()) {
            clientCache.remove(qbAccountId);
            return null;
        }
        return client;
    }
}
