package com.synccloud.filesync.util;

public final class RedirectUrlUtils {
    private RedirectUrlUtils() {
    }

    public static String normalizeBaseUrl(String value) {
        if (value == null) {
            return null;
        }

        String normalized = value.trim();
        if (normalized.isEmpty()) {
            return null;
        }

        if (!startsWithIgnoreCase(normalized, "http://") && !startsWithIgnoreCase(normalized, "https://")) {
            normalized = "http://" + normalized;
        }

        int minLength = startsWithIgnoreCase(normalized, "https://") ? "https://".length() : "http://".length();
        while (normalized.length() > minLength && normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        return normalized;
    }

    private static boolean startsWithIgnoreCase(String value, String prefix) {
        return value.regionMatches(true, 0, prefix, 0, prefix.length());
    }
}
