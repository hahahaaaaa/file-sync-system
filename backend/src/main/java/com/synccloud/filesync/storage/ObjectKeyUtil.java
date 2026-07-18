package com.synccloud.filesync.storage;

public final class ObjectKeyUtil {
    private ObjectKeyUtil() {
    }

    public static String buildFullKey(String accountPrefix, String key) {
        String base = accountPrefix != null ? accountPrefix.trim() : "";
        String rel = key != null ? key.trim() : "";
        if (base.startsWith("/")) base = base.substring(1);
        if (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        if (rel.startsWith("/")) rel = rel.substring(1);
        if (rel.isEmpty()) return base.isEmpty() ? "" : base + "/";
        if (base.isEmpty()) return rel;
        return base + "/" + rel;
    }

    public static String stripAccountPrefix(String accountPrefix, String fullKey) {
        if (fullKey == null) return null;
        String base = accountPrefix != null ? accountPrefix.trim() : "";
        if (base.startsWith("/")) base = base.substring(1);
        if (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        if (base.isEmpty()) return fullKey;
        String prefix = base + "/";
        if (fullKey.startsWith(prefix)) return fullKey.substring(prefix.length());
        return fullKey;
    }

    public static String extractNameFromKey(String key, boolean isDir) {
        if (key == null || key.isBlank()) return "";
        String k = key;
        if (isDir && k.endsWith("/")) k = k.substring(0, k.length() - 1);
        int idx = k.lastIndexOf('/');
        return idx >= 0 ? k.substring(idx + 1) : k;
    }
}

