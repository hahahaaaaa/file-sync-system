package com.synccloud.filesync.util;

/**
 * 文本入库前清洗：PostgreSQL 的 text 不接受 NUL（0x00），
 * UAA 正文里偶发 \u0000 会让整章 insert 报
 * {@code invalid byte sequence for encoding "UTF8": 0x00}。
 *
 * <p>只去掉 NUL 与少量确实无法入库的控制字符，保留换行/制表符，避免改变正文排版。</p>
 */
public final class TextCleaner {

    private TextCleaner() {
    }

    public static String clean(String value) {
        if (value == null || value.isEmpty()) {
            return value;
        }
        boolean needs = false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '\u0000' || c == '\uFFFE' || c == '\uFFFF') {
                needs = true;
                break;
            }
        }
        if (!needs) {
            return value;
        }
        StringBuilder sb = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '\u0000' || c == '\uFFFE' || c == '\uFFFF') {
                continue;
            }
            sb.append(c);
        }
        return sb.toString();
    }
}
