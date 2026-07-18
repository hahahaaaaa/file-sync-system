package com.synccloud.filesync.service.cache;

import com.synccloud.filesync.client.Cloud115ApiClient;
import com.synccloud.filesync.model.cache.DirNode;
import com.synccloud.filesync.model.cache.FileNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * 目录树加载器：负责从 API 加载目录内容并递归构建
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DirectoryTreeLoader {

    private final Cloud115ApiClient apiClient;

    public DirNode loadDirectoryIntoMaps(DirNode base, Map<String, DirNode> idToDir, Map<String, String> pathToId) throws Exception {
        List<Map<String, Object>> content = fetchAllDirectoryItems(base.id());
        DirNode updated = base.copyClearedLoaded(true);

        Set<String> newChildDirIds = new HashSet<>();
        for (Map<String, Object> item : content) {
            String fc = String.valueOf(item.getOrDefault("fc", "1"));
            String fid = (String) item.get("fid");
            String fn = (String) item.get("fn");
            if ("0".equals(fc)) {
                if (fid == null || fid.isEmpty()) continue;
                String childPath = com.synccloud.filesync.model.cache.CacheUtils.joinPath(updated.path(), fn);
                DirNode childOld = idToDir.get(fid);
                if (childOld != null && childOld.path() != null && !Objects.equals(childOld.path(), childPath)) {
                    updateSubtreePaths(idToDir, pathToId, fid, childOld.path(), childPath, updated.id());
                }
                DirNode childExisting = idToDir.get(fid);
                String childName = fn != null ? fn : (childExisting != null ? childExisting.name() : fid);
                boolean loaded = childExisting != null && childExisting.loaded();
                DirNode child = childExisting == null
                        ? new DirNode(fid, childName, childPath, updated.id(), false)
                        : childExisting.copyWithMetaLoaded(childName, childPath, updated.id(), loaded);
                idToDir.put(fid, child);
                pathToId.put(child.path(), child.id());
                updated.childDirIds().add(fid);
                newChildDirIds.add(fid);
            } else {
                if (fid == null || fid.isEmpty()) continue;
                updated.files().add(FileNode.fromApi(item, updated.path()));
            }
        }
        updated.setContentSignature(com.synccloud.filesync.model.cache.CacheUtils.signatureFor(updated));
        return updated;
    }

    public List<Map<String, Object>> fetchAllDirectoryItems(String cid) throws Exception {
        List<Map<String, Object>> all = new ArrayList<>();
        int offset = 0;
        int limit = 1150;
        while (true) {
            List<Map<String, Object>> items = apiClient.getFileList(cid, limit, offset, null);
            if (items == null || items.isEmpty()) break;
            all.addAll(items);
            if (items.size() < limit) break;
            offset += limit;
        }
        return all;
    }

    public static void pruneSubtree(Map<String, DirNode> idToDir, Map<String, String> pathToId, String rootId) {
        if (rootId == null || rootId.isEmpty()) return;
        Deque<String> stack = new ArrayDeque<>();
        stack.push(rootId);
        while (!stack.isEmpty()) {
            String id = stack.pop();
            DirNode n = idToDir.remove(id);
            if (n == null) continue;
            pathToId.remove(n.path());
            for (String childId : n.childDirIds()) {
                stack.push(childId);
            }
        }
    }

    public static void updateSubtreePaths(Map<String, DirNode> idToDir,
                                          Map<String, String> pathToId,
                                          String rootId,
                                          String oldRootPath,
                                          String newRootPath,
                                          String newParentId) {
        if (rootId == null || rootId.isEmpty()) return;
        if (oldRootPath == null || newRootPath == null) return;

        Deque<String> stack = new ArrayDeque<>();
        stack.push(rootId);
        while (!stack.isEmpty()) {
            String id = stack.pop();
            DirNode old = idToDir.get(id);
            if (old == null) continue;
            String newPath = old.path();
            if (newPath != null && newPath.startsWith(oldRootPath)) {
                newPath = newRootPath + newPath.substring(oldRootPath.length());
                if (newPath.isEmpty()) newPath = "/";
            }

            String parentId = old.parentId();
            if (Objects.equals(id, rootId)) {
                parentId = newParentId;
            }

            DirNode updated = new DirNode(old.id(), old.name(), newPath, parentId);
            updated.childDirIds().addAll(old.childDirIds());
            for (FileNode f : old.files()) {
                updated.files().add(f.withParentPath(newPath));
            }
            updated.setContentSignature(old.contentSignature());

            idToDir.put(id, updated);
            if (old.path() != null) {
                pathToId.remove(old.path());
            }
            pathToId.put(updated.path(), updated.id());

            for (String childId : old.childDirIds()) {
                stack.push(childId);
            }
        }
    }
}
