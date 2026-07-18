package com.synccloud.filesync.util;

public final class OperatorContext {
    private static final ThreadLocal<String> OPERATOR = new ThreadLocal<>();

    private OperatorContext() {}

    public static void set(String operator) {
        OPERATOR.set(operator);
    }

    public static String get() {
        return OPERATOR.get();
    }

    public static String getOrDefault(String defaultOperator) {
        String v = OPERATOR.get();
        if (v == null || v.isBlank()) return defaultOperator;
        return v;
    }

    public static void clear() {
        OPERATOR.remove();
    }
}

