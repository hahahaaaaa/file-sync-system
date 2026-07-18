package com.synccloud.filesync.service;

import com.synccloud.filesync.entity.DirectoryCache;
import com.synccloud.filesync.repository.DirectoryCacheRepository;
import com.synccloud.filesync.client.Cloud115ApiClient;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.hibernate.PessimisticLockException;
import org.springframework.context.event.EventListener;
import org.springframework.boot.context.event.ApplicationReadyEvent;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.sql.SQLTimeoutException;
import java.util.ArrayList;

/**
 * 目录缓存服务
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DirectoryCacheService {
    
    private final DirectoryCacheRepository cacheRepository;
    private final Cloud115ApiClient apiClient;
    private final PlatformTransactionManager transactionManager;
    private final Object[] directoryCacheLocks = createDirectoryCacheLocks();
    // 目录子项与内容缓存统一使用 Spring Cache (Caffeine)，与系统目录缓存策略一致

    private static Object[] createDirectoryCacheLocks() {
        Object[] locks = new Object[256];
        for (int i = 0; i < locks.length; i++) {
            locks[i] = new Object();
        }
        return locks;
    }
    
    @EventListener(ApplicationReadyEvent.class)
    @Transactional
    public void initVersionColumnOnReady() {
        try {
            int updated = cacheRepository.initNullVersions();
            if (updated > 0) {
                log.info("初始化目录缓存版本字段: 修复 {} 条旧记录", updated);
            }
        } catch (Exception e) {
            log.warn("初始化目录缓存版本字段失败", e);
        }
    }
    
    /**
     * 根据ID获取目录信息（优先缓存）
     */

    public Map<String, Object> getDirectoryInfo(String dirId, String targetAccountId) {
        if (dirId == null || "0".equals(dirId)) {
            Map<String, Object> root = new HashMap<>();
            root.put("fid", "0");
            root.put("name", "根目录");
            root.put("fn", "根目录");
            root.put("path", "/");
            return root;
        }
        Optional<DirectoryCache> cached = cacheRepository.findFirstByDirectoryId(dirId);
        if (cached.isPresent() && !cached.get().isExpired()) {
            if (cached.get().getDirectoryName() != null) {
                Map<String, Object> info = new HashMap<>();
                info.put("fid", cached.get().getDirectoryId());
                info.put("name", cached.get().getDirectoryName());
                info.put("fn", cached.get().getDirectoryName());
                if (cached.get().getParentId() != null) {
                    info.put("pid", cached.get().getParentId());
                }
                if (cached.get().getDirectoryPath() != null) {
                    info.put("path", cached.get().getDirectoryPath());
                }
                return info;
            }
        }
        try {
            Map<String, Object> info = targetAccountId != null ? apiClient.getFileInfo(dirId, targetAccountId) : apiClient.getFileInfo(dirId);
            if (info != null) {
                String fn = (String) info.getOrDefault("name", info.get("fn"));
                String pid = (String) info.getOrDefault("parent_id", info.get("pid"));
                saveDirectoryInfo(dirId, fn, pid, info);
                JsonNode pathsNode = (JsonNode) info.get("paths");
                StringBuilder fullPath = new StringBuilder();
                if (pathsNode != null && pathsNode.isArray()) {
                    for (JsonNode p : pathsNode) {
                        String n = p.has("file_name") ? p.get("file_name").asText() : (p.has("name") ? p.get("name").asText() : null);
                        if (n != null && !n.isEmpty() && !"根目录".equals(n)) {
                            fullPath.append("/").append(n);
                        }
                    }
                }
                if (fn != null && !fn.isEmpty()) {
                    fullPath.append("/").append(fn);
                }
                if (fullPath.length() > 0) {
                    info.put("path", fullPath.toString());
                }
                return info;
            }
        } catch (Exception e) {
            log.error("获取目录信息失败：{}", dirId, e);
        }
        return null;
    }
    public Map<String, Object> getDirectoryInfo(String dirId) {
        if (dirId == null || "0".equals(dirId)) {
            Map<String, Object> root = new HashMap<>();
            root.put("fid", "0");
            root.put("name", "根目录");
            root.put("fn", "根目录");
            root.put("path", "/");
            return root;
        }
        // 1. Check Cache
        Optional<DirectoryCache> cached = cacheRepository.findFirstByDirectoryId(dirId);
        if (cached.isPresent() && !cached.get().isExpired()) {
            if (cached.get().getDirectoryName() != null) {
                Map<String, Object> info = new HashMap<>();
                info.put("fid", cached.get().getDirectoryId());
                info.put("name", cached.get().getDirectoryName());
                info.put("fn", cached.get().getDirectoryName()); // alias
                if (cached.get().getParentId() != null) {
                    info.put("pid", cached.get().getParentId());
                }
                if (cached.get().getDirectoryPath() != null) {
                    info.put("path", cached.get().getDirectoryPath());
                }
                return info;
            }
        }
        
        // 2. Call API
        try {
            Map<String, Object> info = apiClient.getFileInfo(dirId);
            if (info != null) {
                // 3. Update Cache
                String fn = (String) info.getOrDefault("name", info.get("fn"));
                String pid = (String) info.getOrDefault("parent_id", info.get("pid"));
                
                saveDirectoryInfo(dirId, fn, pid, info);
                
                // 构建完整路径返回给前端
                JsonNode pathsNode = (JsonNode) info.get("paths");
                StringBuilder fullPath = new StringBuilder();
                if (pathsNode != null && pathsNode.isArray()) {
                    for (JsonNode p : pathsNode) {
                        String n = p.has("file_name") ? p.get("file_name").asText() : (p.has("name") ? p.get("name").asText() : null);
                        if (n != null && !n.isEmpty() && !"根目录".equals(n)) {
                            fullPath.append("/").append(n);
                        }
                    }
                }
                if (fn != null && !fn.isEmpty()) {
                    fullPath.append("/").append(fn);
                }
                if (fullPath.length() > 0) {
                    info.put("path", fullPath.toString());
                }
                return info;
            }
        } catch (Exception e) {
            log.error("获取目录信息失败: {}", dirId, e);
        }
        return null;
    }
    
    @Cacheable(value = "directoryChildren", key = "#parentId != null ? #parentId : '0'")
    public List<Map<String, Object>> getDirectoryChildrenCached(String parentId) {
        try {
            List<Map<String, Object>> directories = apiClient.getDirectoryList(parentId != null ? parentId : "0");
            return directories;
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }
    
    @Cacheable(value = "directoryContent", key = "#cid != null ? #cid : '0'")
    public List<Map<String, Object>> getDirectoryContentCached(String cid) {
        String key = cid != null ? cid : "0";
        try {
            List<Map<String, Object>> items = apiClient.getFileList(key, 100, 0, null);
            return items;
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }
    
    @CacheEvict(value = "directoryChildren", key = "#cid != null ? #cid : '0'")
    public void invalidateChildrenCache(String cid) {
        log.debug("清除目录子项缓存: {}", cid);
    }
    
    @CacheEvict(value = "directoryContent", key = "#cid != null ? #cid : '0'")
    public void invalidateContentCache(String cid) {
        log.debug("清除目录内容缓存: {}", cid);
    }
    
    /**
     * 强制刷新目录内容缓存 - 删除后立即调用确保缓存一致性
     */
    public List<Map<String, Object>> refreshDirectoryContentCache(String cid) {
        String key = cid != null ? cid : "0";
        log.info("强制刷新目录内容缓存: {}", key);
        try {
            // 先清除缓存
            invalidateContentCache(key);
            // 立即从API获取最新数据
            List<Map<String, Object>> items = apiClient.getFileList(key, 100, 0, null);
            log.info("目录 {} 刷新完成，获取 {} 个文件", key, items.size());
            return items;
        } catch (Exception e) {
            log.error("刷新目录内容缓存失败: {}", key, e);
            return new ArrayList<>();
        }
    }

    @Transactional
    public void saveDirectoryInfo(String dirId, String name, String parentId) {
        saveDirectoryInfo(dirId, name, parentId, null);
    }

    @Transactional
    public void saveDirectoryInfo(String dirId, String name, String parentId, Map<String, Object> existingInfo) {
        // Try to find ANY entry for this ID
        Optional<DirectoryCache> existing = cacheRepository.findFirstByDirectoryId(dirId);
        
        DirectoryCache cache;
        if (existing.isPresent()) {
            cache = existing.get();
        } else {
            // New entry, need a path. Use unique temp path first.
            cache = DirectoryCache.builder()
                    .directoryId(dirId)
                    .directoryPath("ID_CACHE_" + dirId)
                    .build();
        }
        
        if (name != null) cache.setDirectoryName(name);
        if (parentId != null) cache.setParentId(parentId);

        // 尝试构建真实路径（使用 API 返回的 paths + 自身名称）
        try {
            Map<String, Object> info = existingInfo;
            if (info == null) {
                info = apiClient.getFileInfo(dirId);
            }
            if (info != null) {
                String fn = (String) info.getOrDefault("name", info.get("fn"));
                JsonNode pathsNode = (JsonNode) info.get("paths");
                StringBuilder fullPath = new StringBuilder();
                if (pathsNode != null && pathsNode.isArray()) {
                    for (JsonNode p : pathsNode) {
                        String n = p.has("file_name") ? p.get("file_name").asText() : (p.has("name") ? p.get("name").asText() : null);
                        if (n != null && !n.isEmpty() && !"根目录".equals(n)) {
                            fullPath.append("/").append(n);
                        }
                    }
                }
                if (fn != null && !fn.isEmpty()) {
                    fullPath.append("/").append(fn);
                }
                String normalizedPath = fullPath.length() > 0 ? fullPath.toString() : cache.getDirectoryPath();
                if (normalizedPath != null && !normalizedPath.isEmpty()) {
                    // 处理唯一约束：如已存在同路径记录，则合并
                    Optional<DirectoryCache> conflict = cacheRepository.findByDirectoryPath(normalizedPath);
                    if (conflict.isPresent() && !conflict.get().getId().equals(cache.getId())) {
                        DirectoryCache target = conflict.get();
                        target.setDirectoryId(dirId);
                        target.setDirectoryName(fn != null ? fn : target.getDirectoryName());
                        target.setParentId(parentId != null ? parentId : target.getParentId());
                        target.setExpiresAt(LocalDateTime.now().plusHours(24));
                        if (target.getVersion() == null) {
                            target.setVersion(0L);
                        }
                        runWithRetry(() -> {
                            cacheRepository.save(target);
                        });
                        if (existing.isPresent()) {
                            DirectoryCache stale = cache;
                            stale.setExpiresAt(LocalDateTime.now().minusMinutes(1));
                            if (stale.getVersion() == null) {
                                stale.setVersion(0L);
                            }
                            runWithRetry(() -> {
                                cacheRepository.save(stale);
                            });
                        }
                        cache = target;
                    } else {
                        cache.setDirectoryPath(normalizedPath);
                    }
                }
            }
        } catch (Exception e) {
            log.warn("构建目录真实路径失败: {}", dirId);
        }
        cache.setExpiresAt(LocalDateTime.now().plusHours(24));
        final DirectoryCache toSaveInfo = cache;
        if (toSaveInfo.getVersion() == null) {
            toSaveInfo.setVersion(0L);
        }
        runWithRetry(() -> {
            cacheRepository.save(toSaveInfo);
        });
    }

    /**
     * 获取目录ID（优先从缓存获取）
     */
    @Cacheable(value = "directoryCache", key = "#path")
    public String getDirectoryId(String path) {
        if (path == null || path.isEmpty() || "/".equals(path)) {
            return "0";
        }
        
        String normalizedPath = "/" + path.replaceAll("^/+|/+$", "");
        
        // 先从数据库缓存查找
        Optional<DirectoryCache> cached = cacheRepository.findByDirectoryPath(normalizedPath);
        if (cached.isPresent() && !cached.get().isExpired()) {
            log.debug("使用缓存的目录ID: {} -> {}", normalizedPath, cached.get().getDirectoryId());
            return cached.get().getDirectoryId();
        }
        
        // 从API查找
        try {
            String directoryId = resolveDirectoryPath(normalizedPath);
            if (directoryId != null) {
                saveCache(normalizedPath, directoryId);
            }
            return directoryId;
        } catch (Exception e) {
            log.error("解析目录路径失败: {}", normalizedPath, e);
            return null;
        }
    }
    
    /**
     * 解析目录路径获取ID
     */
    private String resolveDirectoryPath(String path) throws Exception {
        String[] parts = path.replaceAll("^/+", "").split("/");
        String currentId = "0";
        
        for (String part : parts) {
            if (part.isEmpty()) continue;
            
            String directoryId = apiClient.getDirectoryIdByName(part, currentId);
            if (directoryId == null) {
                log.warn("找不到目录: {} (父目录ID: {})", part, currentId);
                return null;
            }
            currentId = directoryId;
        }
        
        return currentId;
    }
    
    /**
     * 保存缓存
     */
    public void saveCache(String path, String directoryId) {
        String lockKey = path != null ? path : "/";
        synchronized (directoryCacheLock(lockKey)) {
            TransactionTemplate template = new TransactionTemplate(transactionManager);
            template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            try {
                template.executeWithoutResult(status -> saveCacheInTransaction(path, directoryId));
            } catch (DataIntegrityViolationException ex) {
                log.warn("目录缓存唯一键冲突，重试合并: {} -> {}", path, directoryId);
                template.executeWithoutResult(status -> mergeCacheAfterDuplicate(path, directoryId));
            }
        }
    }

    private Object directoryCacheLock(String path) {
        return directoryCacheLocks[Math.floorMod(path.hashCode(), directoryCacheLocks.length)];
    }

    private void saveCacheInTransaction(String path, String directoryId) {
        if (directoryId != null && "0".equals(directoryId)) {
            // 根目录特殊处理：不调用API
            Optional<DirectoryCache> existingRoot = cacheRepository.findByDirectoryPath("/");
            DirectoryCache cache = existingRoot.orElse(DirectoryCache.builder()
                    .directoryPath("/")
                    .build());
            cache.setDirectoryId("0");
            cache.setDirectoryName("根目录");
            cache.setParentId(null);
            cache.setExpiresAt(LocalDateTime.now().plusHours(24));
            if (cache.getVersion() == null) cache.setVersion(0L);
            runWithRetry(() -> cacheRepository.save(cache));
            return;
        }
        Optional<DirectoryCache> existing = cacheRepository.findByDirectoryPath(path);
        
        DirectoryCache cache = existing.orElse(DirectoryCache.builder()
                .directoryPath(path)
                .build());
        
        cache.setDirectoryId(directoryId);
        try {
            Map<String, Object> info = apiClient.getFileInfo(directoryId);
            if (info != null) {
                String fn = (String) info.getOrDefault("name", info.get("fn"));
                String pid = (String) info.getOrDefault("parent_id", info.get("pid"));
                JsonNode pathsNode = (JsonNode) info.get("paths");
                if (fn != null && !fn.isEmpty()) {
                    cache.setDirectoryName(fn);
                }
                if (pid != null && !pid.isEmpty()) {
                    cache.setParentId(pid);
                }
                StringBuilder fullPath = new StringBuilder();
                if (pathsNode != null && pathsNode.isArray()) {
                    for (JsonNode p : pathsNode) {
                        String n = p.has("file_name") ? p.get("file_name").asText() : (p.has("name") ? p.get("name").asText() : null);
                        if (n != null && !n.isEmpty() && !"根目录".equals(n)) {
                            fullPath.append("/").append(n);
                        }
                    }
                }
                if (fn != null && !fn.isEmpty()) {
                    fullPath.append("/").append(fn);
                }
                String normalizedPath = fullPath.length() > 0 ? fullPath.toString() : null;
                if (normalizedPath != null) {
                    // 处理唯一约束冲突
                    Optional<DirectoryCache> conflict = cacheRepository.findByDirectoryPath(normalizedPath);
                    if (conflict.isPresent() && !conflict.get().getId().equals(cache.getId())) {
                        DirectoryCache target = conflict.get();
                        target.setDirectoryId(directoryId);
                        target.setDirectoryName(fn != null ? fn : target.getDirectoryName());
                        target.setParentId(pid != null ? pid : target.getParentId());
                        target.setExpiresAt(LocalDateTime.now().plusHours(24));
                        if (target.getVersion() == null) {
                            target.setVersion(0L);
                        }
                        runWithRetry(() -> {
                            cacheRepository.save(target);
                        });
                        existing.ifPresent(c -> {
                            c.setExpiresAt(LocalDateTime.now().minusMinutes(1));
                            if (c.getVersion() == null) {
                                c.setVersion(0L);
                            }
                            runWithRetry(() -> {
                                cacheRepository.save(c);
                            });
                        });
                        cache = target;
                    } else {
                        cache.setDirectoryPath(normalizedPath);
                    }
                }
            }
        } catch (Exception e) {
            log.warn("获取目录名称失败，使用路径名推断: {}", directoryId);
            // 回退：使用路径末段作为名称
            String[] parts = path.split("/");
            if (parts.length > 0) {
                String last = parts[parts.length - 1];
                if (last != null && !last.isEmpty()) {
                    cache.setDirectoryName(last);
                }
            }
        }
        cache.setExpiresAt(LocalDateTime.now().plusHours(24));
        final DirectoryCache toSaveCache = cache;
        if (toSaveCache.getVersion() == null) {
            toSaveCache.setVersion(0L);
        }
        runWithRetry(() -> {
            cacheRepository.save(toSaveCache);
        });
        log.info("缓存目录ID: {} -> {}", path, directoryId);
    }

    private void mergeCacheAfterDuplicate(String path, String directoryId) {
        DirectoryCache cache = cacheRepository.findByDirectoryPath(path)
                .orElse(DirectoryCache.builder()
                        .directoryPath(path)
                        .build());
        cache.setDirectoryId(directoryId);
        if (cache.getDirectoryName() == null && path != null) {
            String[] parts = path.split("/");
            if (parts.length > 0) {
                String last = parts[parts.length - 1];
                if (last != null && !last.isEmpty()) {
                    cache.setDirectoryName(last);
                }
            }
        }
        cache.setExpiresAt(LocalDateTime.now().plusHours(24));
        if (cache.getVersion() == null) {
            cache.setVersion(0L);
        }
        cacheRepository.save(cache);
    }
    
    /**
     * 刷新指定目录缓存
     */
    @CacheEvict(value = "directoryCache", key = "#path")
    @Transactional
    public String refreshCache(String path) {
        String normalizedPath = "/" + path.replaceAll("^/+|/+$", "");
        try {
            cacheRepository.initNullVersions();
        } catch (Exception ignored) {}
        cacheRepository.findByDirectoryPath(normalizedPath).ifPresent(c -> {
            c.setExpiresAt(LocalDateTime.now().minusMinutes(1));
            if (c.getVersion() == null) {
                c.setVersion(0L);
            }
            cacheRepository.save(c);
        });
        String resolvedId = null;
        try {
            Map<String, Object> info = apiClient.getFileInfoByPath(normalizedPath);
            if (info != null && info.get("file_id") != null) {
                resolvedId = String.valueOf(info.get("file_id"));
            }
        } catch (Exception ignored) {
        }
        if (resolvedId != null && !resolvedId.isBlank()) {
            saveCache(normalizedPath, resolvedId);
            return resolvedId;
        }
        return getDirectoryId(normalizedPath);
    }
    
    /**
     * 清除所有缓存
     */
    @CacheEvict(value = "directoryCache", allEntries = true)
    @Transactional
    public void clearAllCache() {
        cacheRepository.deleteAll();
        log.info("已清除所有目录缓存");
    }
    
    /**
     * 获取所有缓存
     */
    public List<DirectoryCache> getAllCaches() {
        return cacheRepository.findAll();
    }
    
    /**
     * 定时清理过期缓存
     */
    @Scheduled(fixedRate = 3600000) // 每小时执行一次
    @Transactional
    public void cleanupExpiredCaches() {
        List<DirectoryCache> expired = cacheRepository.findExpiredCaches(LocalDateTime.now());
        int count = 0;
        for (DirectoryCache d : expired) {
            try {
                runWithRetry(() -> {
                    cacheRepository.deleteById(d.getId());
                });
                count++;
                if (count >= 500) {
                    break;
                }
            } catch (RuntimeException ignored) {
            }
        }
        if (count > 0) {
            log.info("清理了 {} 个过期目录缓存", count);
        }
    }
    
    private void runWithRetry(Runnable r) {
        int attempts = 0;
        long delay = 100;
        while (true) {
            try {
                r.run();
                return;
            } catch (RuntimeException ex) {
                if (!isLockTimeout(ex) || attempts >= 2) {
                    throw ex;
                }
                try {
                    Thread.sleep(delay);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                }
                attempts++;
                delay *= 3;
            }
        }
    }
    
    private boolean isLockTimeout(Throwable ex) {
        Throwable t = ex;
        while (t != null) {
            if (t instanceof SQLTimeoutException || t instanceof PessimisticLockException) {
                return true;
            }
            t = t.getCause();
        }
        return false;
    }
}
