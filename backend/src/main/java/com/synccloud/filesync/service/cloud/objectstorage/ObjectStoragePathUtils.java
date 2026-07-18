package com.synccloud.filesync.service.cloud.objectstorage;

import org.springframework.stereotype.Component;

/**
 * 对象存储路径工具
 */
@Component
public class ObjectStoragePathUtils {

    public String normalizeObjectStoragePrefix(String cloudPath) {
        if (cloudPath == null) return "";
        String p = cloudPath.trim();
        if (p.startsWith("/")) p = p.substring(1);
        if (p.isEmpty()) return "";
        if (p.endsWith("/")) p = p.substring(0, p.length() - 1);
        return p;
    }

    public String joinObjectKey(String basePrefix, String relativePath) {
        String rel = relativePath != null ? relativePath.replace("\\", "/") : "";
        if (rel.startsWith("/")) rel = rel.substring(1);
        if (basePrefix == null || basePrefix.isBlank()) return rel;
        if (rel.isBlank()) return basePrefix;
        return basePrefix + "/" + rel;
    }

    public String stripPrefix(String key, String basePrefix) {
        if (key == null) return "";
        if (basePrefix == null || basePrefix.isBlank()) return key;
        String prefix = basePrefix.endsWith("/") ? basePrefix : basePrefix + "/";
        if (key.startsWith(prefix)) return key.substring(prefix.length());
        return key;
    }
}
