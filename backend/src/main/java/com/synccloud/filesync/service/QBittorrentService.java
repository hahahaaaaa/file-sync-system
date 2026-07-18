package com.synccloud.filesync.service;

import com.synccloud.filesync.client.QBittorrentApiClient;
import com.synccloud.filesync.entity.QBittorrentAccount;
import com.synccloud.filesync.entity.QBittorrentExcludedTerm;
import com.synccloud.filesync.entity.QBittorrentTorrentNotifyState;
import com.synccloud.filesync.repository.QBittorrentAccountRepository;
import com.synccloud.filesync.repository.QBittorrentExcludedTermRepository;
import com.synccloud.filesync.repository.QBittorrentTorrentNotifyStateRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import jakarta.annotation.PostConstruct;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

@Service
@Slf4j
@RequiredArgsConstructor
public class QBittorrentService {
    private final QBittorrentAccountRepository accountRepository;
    private final QBittorrentExcludedTermRepository excludedTermRepository;
    private final LogStreamService logStreamService;
    private final SimpMessagingTemplate messagingTemplate;
    private final EmbyAutoRefreshService embyRefreshService;
    private final FileWatchForQBService fileWatchForQBService;
    private final EmailAlertNotificationService alertNotificationService;
    private final QBittorrentTorrentNotifyStateRepository torrentNotifyStateRepository;
    private final Map<Long, QBittorrentApiClient> clientCache = new ConcurrentHashMap<>();
    private final Map<String, Long> completedNotified = new ConcurrentHashMap<>();
    private final Set<String> failedNotified = ConcurrentHashMap.newKeySet();
    private final Map<Long, List<String>> categoriesCache = new ConcurrentHashMap<>();
    private final Map<Long, Long> categoriesCacheAtMs = new ConcurrentHashMap<>();
    private final Set<String> completedPrimed = ConcurrentHashMap.newKeySet();
    private final Set<String> seenIncomplete = ConcurrentHashMap.newKeySet();

    @PostConstruct
    public void initNotifyStateCache() {
        try {
            List<QBittorrentTorrentNotifyState> rows = torrentNotifyStateRepository.findAll();
            for (QBittorrentTorrentNotifyState r : rows) {
                if (r == null || r.getAccountId() == null || r.getTorrentHash() == null) continue;
                String key = r.getAccountId() + ":" + r.getTorrentHash();
                completedNotified.put(key, r.getLastCompletedOn() != null ? r.getLastCompletedOn() : -1L);
                completedPrimed.add(key);
            }
        } catch (Exception e) {
            log.warn("加载BT完成告警去重缓存失败: {}", e.getMessage());
        }
    }

    public List<QBittorrentAccount> findAllAccounts() {
        return accountRepository.findAll();
    }

    public Optional<QBittorrentAccount> findAccountById(Long id) {
        return accountRepository.findById(id);
    }

    @Transactional
    public QBittorrentAccount saveAccount(QBittorrentAccount account) {
        QBittorrentAccount saved = accountRepository.save(account);
        clientCache.remove(saved.getId());
        logStreamService.info("QBittorrentService", 
                account.getId() == null ? "新增QB账户: " + saved.getName() : "更新QB账户: " + saved.getName(),
                Map.of("accountId", saved.getId(), "serverUrl", saved.getServerUrl()));
        return saved;
    }

    @Transactional
    public void deleteAccount(Long id) {
        accountRepository.deleteById(id);
        clientCache.remove(id);
        excludedTermRepository.findByAccountId(id).forEach(term -> 
                excludedTermRepository.deleteById(term.getId()));
        logStreamService.info("QBittorrentService", "删除QB账户", Map.of("accountId", id));
    }

    public boolean testConnection(Long accountId) {
        QBittorrentAccount account = accountRepository.findById(accountId).orElse(null);
        if (account == null) return false;
        QBittorrentApiClient client = getClient(account);
        return client != null && client.login();
    }

    public List<QBittorrentApiClient.TorrentInfo> getTorrents(Long accountId) {
        QBittorrentApiClient client = getAuthenticatedClient(accountId);
        if (client == null) return Collections.emptyList();
        return client.getTorrents();
    }

    public QBittorrentApiClient.TorrentInfo getTorrent(Long accountId, String hash) {
        QBittorrentApiClient client = getAuthenticatedClient(accountId);
        if (client == null) return null;
        return client.getTorrent(hash);
    }

    public List<QBittorrentApiClient.TorrentFile> getTorrentFiles(Long accountId, String hash) {
        QBittorrentApiClient client = getAuthenticatedClient(accountId);
        if (client == null) return Collections.emptyList();
        return client.getTorrentFiles(hash);
    }

    public boolean addTorrent(Long accountId, String url, String savePath, String category) {
        QBittorrentApiClient client = getAuthenticatedClient(accountId);
        if (client == null) return false;
        boolean success = client.addTorrent(url, savePath, category);
        logStreamService.info("QBittorrentService", 
                success ? "添加种子成功" : "添加种子失败",
                Map.of("accountId", accountId, "url", url, "savePath", savePath));
        try {
            alertNotificationService.notifyQBittorrentAddTorrent(success, accountId, url, savePath, category, success ? null : "qBittorrent返回失败");
        } catch (Exception ignored) {
        }
        return success;
    }

    public QBittorrentApiClient.CallResult addTorrentAdvanced(Long accountId, QBittorrentApiClient.AddTorrentOptions options) {
        QBittorrentApiClient client = getAuthenticatedClient(accountId);
        if (client == null) return QBittorrentApiClient.CallResult.fail("账户未启用或登录失败");
        QBittorrentApiClient.CallResult res = client.addTorrentAdvanced(options);
        Map<String, Object> extra = new HashMap<>();
        extra.put("accountId", accountId);
        extra.put("urls", options != null ? options.getUrls() : null);
        extra.put("savePath", options != null ? options.getSavePath() : null);
        extra.put("category", options != null ? options.getCategory() : null);
        extra.put("tags", options != null ? options.getTags() : null);
        extra.put("paused", options != null ? options.getPaused() : null);
        logStreamService.info("QBittorrentService", res.isSuccess() ? "添加种子成功(高级)" : "添加种子失败(高级)", extra);
        try {
            alertNotificationService.notifyQBittorrentAddTorrent(res.isSuccess(), accountId, options != null ? options.getUrls() : null, options != null ? options.getSavePath() : null, options != null ? options.getCategory() : null, res.isSuccess() ? null : res.getMessage());
        } catch (Exception ignored) {
        }
        return res;
    }

    public QBittorrentApiClient.CallResult addTorrentFromFile(Long accountId, byte[] torrentData, String savePath, String category, QBittorrentApiClient.AddTorrentOptions options) {
        QBittorrentApiClient client = getAuthenticatedClient(accountId);
        if (client == null) return QBittorrentApiClient.CallResult.fail("账户未启用或登录失败");
        QBittorrentApiClient.CallResult res = client.addTorrentFromFile(torrentData, savePath, category, options);
        Map<String, Object> extra = new HashMap<>();
        extra.put("accountId", accountId);
        extra.put("savePath", savePath);
        extra.put("category", category);
        extra.put("tags", options != null ? options.getTags() : null);
        logStreamService.info("QBittorrentService", res.isSuccess() ? "添加种子文件成功" : "添加种子文件失败", extra);
        try {
            alertNotificationService.notifyQBittorrentAddTorrent(res.isSuccess(), accountId, "torrentFile", savePath, category, res.isSuccess() ? null : res.getMessage());
        } catch (Exception ignored) {
        }
        return res;
    }

    public boolean ingestAddTorrent(Long accountId, String url, String savePath, String category, String source, String requester) {
        Long finalAccountId = accountId;
        if (finalAccountId == null) {
            finalAccountId = accountRepository.findByEnabledTrue().stream().findFirst().map(QBittorrentAccount::getId).orElse(null);
        }
        if (finalAccountId == null) return false;
        QBittorrentApiClient client = getAuthenticatedClient(finalAccountId);
        if (client == null) return false;
        boolean success = client.addTorrent(url, savePath, category);
        Map<String, Object> extra = new HashMap<>();
        extra.put("accountId", finalAccountId);
        extra.put("url", url);
        extra.put("savePath", savePath);
        extra.put("category", category);
        extra.put("source", source);
        extra.put("requester", requester);
        logStreamService.info("QBittorrentIngest", success ? "添加种子成功" : "添加种子失败", extra);
        try {
            alertNotificationService.notifyQBittorrentAddTorrent(success, finalAccountId, url, savePath, category, success ? null : "qBittorrent返回失败");
        } catch (Exception ignored) {
        }
        return success;
    }

    public boolean deleteTorrent(Long accountId, String hash, boolean deleteFiles) {
        QBittorrentApiClient client = getAuthenticatedClient(accountId);
        if (client == null) return false;
        boolean success = client.deleteTorrent(hash, deleteFiles);
        logStreamService.info("QBittorrentService",
                success ? "删除种子成功" : "删除种子失败",
                Map.of("accountId", accountId, "hash", hash, "deleteFiles", deleteFiles));
        return success;
    }

    public boolean pauseTorrent(Long accountId, String hash) {
        QBittorrentApiClient client = getAuthenticatedClient(accountId);
        if (client == null) return false;
        return client.pauseTorrent(hash);
    }

    public boolean resumeTorrent(Long accountId, String hash) {
        QBittorrentApiClient client = getAuthenticatedClient(accountId);
        if (client == null) return false;
        return client.resumeTorrent(hash);
    }

    public boolean renameTorrent(Long accountId, String hash, String name) {
        QBittorrentApiClient client = getAuthenticatedClient(accountId);
        if (client == null) return false;
        if (hash == null || hash.isBlank() || name == null || name.isBlank()) return false;
        boolean success = client.renameTorrent(hash, name);
        logStreamService.info("QBittorrentService",
                success ? "重命名种子成功" : "重命名种子失败",
                Map.of("accountId", accountId, "hash", hash, "name", name));
        return success;
    }

    public boolean setFilePriority(Long accountId, String hash, List<Integer> fileIds, int priority) {
        QBittorrentApiClient client = getAuthenticatedClient(accountId);
        if (client == null) return false;
        return client.setFilePriority(hash, fileIds, priority);
    }

    public void processExcludedTerms(Long accountId) {
        QBittorrentAccount account = accountRepository.findById(accountId).orElse(null);
        if (account == null || !Boolean.TRUE.equals(account.getEnabled())) return;

        QBittorrentApiClient client = getAuthenticatedClient(accountId);
        if (client == null) return;

        List<QBittorrentExcludedTerm> terms = excludedTermRepository.findByAccountIdAndEnabledTrue(accountId);
        if (terms.isEmpty()) return;

        List<QBittorrentApiClient.TorrentInfo> torrents = client.getTorrents();
        for (QBittorrentApiClient.TorrentInfo torrent : torrents) {
            processTorrentExcludedTerms(client, torrent, terms);
        }
    }

    public List<String> exportExcludedTerms(Long accountId) {
        return excludedTermRepository.findByAccountId(accountId).stream()
                .filter(t -> t.getTerm() != null && !t.getTerm().isBlank())
                .map(t -> t.getTerm().trim())
                .distinct()
                .toList();
    }

    public List<String> getCategories(Long accountId) {
        QBittorrentApiClient client = getAuthenticatedClient(accountId);
        if (client == null) return Collections.emptyList();
        return client.getCategories();
    }

    public Map<String, Object> getPreferences(Long accountId) {
        QBittorrentApiClient client = getAuthenticatedClient(accountId);
        if (client == null) return Collections.emptyMap();
        return client.getPreferences();
    }

    public QBittorrentApiClient.CallResult setPreferences(Long accountId, Map<String, Object> preferences) {
        QBittorrentApiClient client = getAuthenticatedClient(accountId);
        if (client == null) return QBittorrentApiClient.CallResult.fail("账户未启用或登录失败");
        return client.setPreferences(preferences);
    }

    public Map<String, Object> getTransferLimits(Long accountId) {
        QBittorrentApiClient client = getAuthenticatedClient(accountId);
        if (client == null) return Collections.emptyMap();
        Map<String, Object> m = new HashMap<>();
        m.put("downloadLimit", client.getDownloadLimit());
        m.put("uploadLimit", client.getUploadLimit());
        m.put("speedLimitsMode", client.getSpeedLimitsMode());
        return m;
    }

    public QBittorrentApiClient.CallResult setDownloadLimit(Long accountId, long bytesPerSec) {
        QBittorrentApiClient client = getAuthenticatedClient(accountId);
        if (client == null) return QBittorrentApiClient.CallResult.fail("账户未启用或登录失败");
        return client.setDownloadLimit(bytesPerSec);
    }

    public QBittorrentApiClient.CallResult setUploadLimit(Long accountId, long bytesPerSec) {
        QBittorrentApiClient client = getAuthenticatedClient(accountId);
        if (client == null) return QBittorrentApiClient.CallResult.fail("账户未启用或登录失败");
        return client.setUploadLimit(bytesPerSec);
    }

    public QBittorrentApiClient.CallResult toggleSpeedLimitsMode(Long accountId) {
        QBittorrentApiClient client = getAuthenticatedClient(accountId);
        if (client == null) return QBittorrentApiClient.CallResult.fail("账户未启用或登录失败");
        return client.toggleSpeedLimitsMode();
    }

    public List<Map<String, Object>> getMainLog(Long accountId, Integer lastKnownId, Boolean normal, Boolean info, Boolean warning, Boolean critical) {
        QBittorrentApiClient client = getAuthenticatedClient(accountId);
        if (client == null) return Collections.emptyList();
        return client.getMainLog(lastKnownId, normal, info, warning, critical);
    }

    private void processTorrentExcludedTerms(QBittorrentApiClient client, 
            QBittorrentApiClient.TorrentInfo torrent, List<QBittorrentExcludedTerm> terms) {
        List<QBittorrentApiClient.TorrentFile> files = client.getTorrentFiles(torrent.getHash());
        if (files.isEmpty()) return;

        List<Integer> excludeIds = new ArrayList<>();
        List<Integer> includeIds = new ArrayList<>();

        for (QBittorrentApiClient.TorrentFile file : files) {
            String cleanName = file.getName().replace(" ", "");
            List<String> hitRules = new ArrayList<>();
            
            for (QBittorrentExcludedTerm term : terms) {
                if (cleanName.contains(term.getTerm().replace(" ", ""))) {
                    hitRules.add(term.getTerm());
                }
            }

            if (!hitRules.isEmpty()) {
                excludeIds.add(file.getIndex());
                logStreamService.info("QBittorrentService", "文件命中排除规则",
                        Map.of("torrentHash", torrent.getHash(), "fileName", file.getName(), 
                                "hitRules", String.join(",", hitRules)));
            } else {
                includeIds.add(file.getIndex());
            }
        }

        if (!excludeIds.isEmpty()) {
            client.setFilePriority(torrent.getHash(), excludeIds, 0);
        }
        if (!includeIds.isEmpty()) {
            client.setFilePriority(torrent.getHash(), includeIds, 1);
        }
    }

    public List<QBittorrentExcludedTerm> getExcludedTerms(Long accountId) {
        return excludedTermRepository.findByAccountId(accountId);
    }

    @Transactional
    public QBittorrentExcludedTerm addExcludedTerm(Long accountId, String term, String description) {
        QBittorrentExcludedTerm excludedTerm = new QBittorrentExcludedTerm();
        excludedTerm.setAccountId(accountId);
        excludedTerm.setTerm(term);
        excludedTerm.setDescription(description);
        excludedTerm.setEnabled(true);
        return excludedTermRepository.save(excludedTerm);
    }

    @Transactional
    public void deleteExcludedTerm(Long termId) {
        excludedTermRepository.deleteById(termId);
    }

    @Transactional
    public void importExcludedTerms(Long accountId, List<String> terms) {
        for (String term : terms) {
            if (term != null && !term.trim().isEmpty()) {
                QBittorrentExcludedTerm excludedTerm = new QBittorrentExcludedTerm();
                excludedTerm.setAccountId(accountId);
                excludedTerm.setTerm(term.trim());
                excludedTerm.setEnabled(true);
                excludedTermRepository.save(excludedTerm);
            }
        }
        logStreamService.info("QBittorrentService", "导入排除规则",
                Map.of("accountId", accountId, "count", terms.size()));
    }

    @Scheduled(fixedRate = 60000)
    public void scheduledProcessExcludedTerms() {
        List<QBittorrentAccount> accounts = accountRepository.findByEnabledTrue();
        LocalDateTime now = LocalDateTime.now();
        for (QBittorrentAccount account : accounts) {
            if (Boolean.TRUE.equals(account.getAutoProcessExcluded())) {
                LocalDateTime lastRun = account.getLastProcessExcludedTime();
                long intervalMinutes = account.getProcessExcludedIntervalMinutes() != null ? account.getProcessExcludedIntervalMinutes() : 60;
                
                if (lastRun == null || java.time.Duration.between(lastRun, now).toMinutes() >= intervalMinutes) {
                    try {
                        logStreamService.info("QBittorrentScheduler", "开始定时处理排除规则", 
                                Map.of("accountId", account.getId(), "accountName", account.getName()));
                        processExcludedTerms(account.getId());
                        account.setLastProcessExcludedTime(now);
                        accountRepository.save(account);
                    } catch (Exception e) {
                        log.error("定时处理排除规则失败: accountId={}, error={}", account.getId(), e.getMessage());
                    }
                }
            }
        }
    }

    @Scheduled(fixedRate = 5000)
    public void syncTorrentProgress() {
        List<QBittorrentAccount> accounts = accountRepository.findByEnabledTrue();
        for (QBittorrentAccount account : accounts) {
            try {
                QBittorrentApiClient client = getAuthenticatedClient(account.getId());
                if (client == null) continue;

                List<QBittorrentApiClient.TorrentInfo> torrents = client.getTorrents();
                fileWatchForQBService.startWatching(account.getId());
                fileWatchForQBService.syncTorrentPaths(account.getId());
                Set<String> currentHashes = new HashSet<>();
                for (QBittorrentApiClient.TorrentInfo t : torrents) {
                    if (t == null || t.getHash() == null) continue;
                    currentHashes.add(t.getHash());
                    if (t.getContentPath() != null) {
                        fileWatchForQBService.updateTorrentPathMap(account.getId(), t.getHash(), t.getContentPath());
                    }
                    String state = t.getState();
                    if (state != null && (state.equalsIgnoreCase("error") || state.equalsIgnoreCase("missingFiles"))) {
                        String key = account.getId() + ":" + t.getHash();
                        if (failedNotified.add(key)) {
                            String reason = state.equalsIgnoreCase("missingFiles") ? "文件丢失/路径不可用(missingFiles)" : "qBittorrent状态=error";
                            try {
                                alertNotificationService.notifyQBittorrentTorrentFailed(account.getId(), account.getName(), t, reason);
                            } catch (Exception ignored) {
                            }
                        }
                    }
                    boolean completed = t.getProgress() != null && t.getProgress() >= 1.0;
                    String key = account.getId() + ":" + t.getHash();
                    if (!completed) {
                        seenIncomplete.add(key);
                        continue;
                    }
                    Long marker = t.getCompletionOn() != null ? t.getCompletionOn() : -1L;
                    Long lastMarker = completedNotified.get(key);
                    if (lastMarker == null) {
                        completedNotified.put(key, marker);
                        upsertNotifyState(account.getId(), t.getHash(), marker);
                        completedPrimed.add(key);
                        if (seenIncomplete.contains(key)) {
                            embyRefreshService.onTorrentCompleted(account.getId(), t.getHash(), t.getSavePath(), t.getCategory());
                            try {
                                alertNotificationService.notifyQBittorrentTorrentCompleted(account.getId(), account.getName(), t);
                            } catch (Exception ignored) {
                            }
                        }
                        continue;
                    }
                    if (!Objects.equals(lastMarker, marker)) {
                        completedNotified.put(key, marker);
                        upsertNotifyState(account.getId(), t.getHash(), marker);
                        completedPrimed.add(key);
                        embyRefreshService.onTorrentCompleted(account.getId(), t.getHash(), t.getSavePath(), t.getCategory());
                        try {
                            alertNotificationService.notifyQBittorrentTorrentCompleted(account.getId(), account.getName(), t);
                        } catch (Exception ignored) {
                        }
                    }
                }
                if (!currentHashes.isEmpty()) {
                    completedNotified.keySet().removeIf(k -> k != null && k.startsWith(account.getId() + ":") && !currentHashes.contains(k.substring(k.indexOf(':') + 1)));
                    failedNotified.removeIf(k -> k != null && k.startsWith(account.getId() + ":") && !currentHashes.contains(k.substring(k.indexOf(':') + 1)));
                    completedPrimed.removeIf(k -> k != null && k.startsWith(account.getId() + ":") && !currentHashes.contains(k.substring(k.indexOf(':') + 1)));
                    seenIncomplete.removeIf(k -> k != null && k.startsWith(account.getId() + ":") && !currentHashes.contains(k.substring(k.indexOf(':') + 1)));
                }
                long nowMs = System.currentTimeMillis();
                Long lastAt = categoriesCacheAtMs.get(account.getId());
                if (lastAt == null || nowMs - lastAt > 30000) {
                    try {
                        List<String> categories = client.getCategories();
                        categoriesCache.put(account.getId(), categories != null ? categories : Collections.emptyList());
                        categoriesCacheAtMs.put(account.getId(), nowMs);
                    } catch (Exception ignored) {
                    }
                }
                Map<String, Object> progressData = new HashMap<>();
                progressData.put("accountId", account.getId());
                progressData.put("accountName", account.getName());
                progressData.put("torrents", torrents);
                progressData.put("transferInfo", client.getTransferInfo());
                progressData.put("categories", categoriesCache.getOrDefault(account.getId(), Collections.emptyList()));

                messagingTemplate.convertAndSend("/topic/qbittorrent-progress", progressData);
            } catch (Exception e) {
                log.warn("同步种子进度失败: {}", e.getMessage());
            }
        }
    }

    private QBittorrentApiClient getAuthenticatedClient(Long accountId) {
        QBittorrentAccount account = accountRepository.findById(accountId).orElse(null);
        if (account == null || !Boolean.TRUE.equals(account.getEnabled())) return null;

        QBittorrentApiClient client = getClient(account);
        if (client == null) return null;

        if (!client.login()) {
            clientCache.remove(accountId);
            return null;
        }
        return client;
    }

    private QBittorrentApiClient getClient(QBittorrentAccount account) {
        return clientCache.computeIfAbsent(account.getId(), id -> 
                new QBittorrentApiClient(account));
    }

    private void upsertNotifyState(Long accountId, String hash, Long completedOn) {
        try {
            if (accountId == null || hash == null || hash.isBlank()) return;
            QBittorrentTorrentNotifyState row = torrentNotifyStateRepository
                    .findByAccountIdAndTorrentHash(accountId, hash)
                    .orElseGet(() -> {
                        QBittorrentTorrentNotifyState r = new QBittorrentTorrentNotifyState();
                        r.setAccountId(accountId);
                        r.setTorrentHash(hash);
                        return r;
                    });
            row.setLastCompletedOn(completedOn != null ? completedOn : -1L);
            torrentNotifyStateRepository.save(row);
        } catch (Exception ignored) {
        }
    }
}
