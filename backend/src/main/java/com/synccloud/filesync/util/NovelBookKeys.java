package com.synccloud.filesync.util;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 书/章节的归一化身份（§B3.1、§B3.3）。
 *
 * <p>{@code book_key = normalize_title(series_title or title) + '\u001f' + normalize_author(author)}，
 * 作者为空时返回 null（不参与任何合并或整本跳过）。规则与 PostgreSQL 的
 * {@code novel_book_key()} / {@code novel_chapter_key()} 保持一致，改动时必须同步迁移与单测。</p>
 */
public final class NovelBookKeys {
    private static final char SEPARATOR = '\u001f';
    private static final Pattern WHITESPACE = Pattern.compile("[\\s\\u3000]+");
    private static final Pattern PUNCTUATION = Pattern.compile("[【】\\[\\]()（）《》〈〉<>「」『』{}]");
    private static final Pattern NOISE_WORDS = Pattern.compile("(更新至|连载中|已完结|全文完|完本|全本)");
    private static final Pattern LEADING_ZERO = Pattern.compile("第0+([0-9]+)");
    private static final Pattern CHAPTER_PREFIX = Pattern.compile("^第[0-9零一二三四五六七八九十百千两]+[章节话回]");
    private static final Pattern CHAPTER_NO_ONLY = Pattern.compile("^[0-9]+[章节话回]?$");
    private static final Pattern CHAPTER_NO_IN_TITLE =
            Pattern.compile("第([0-9零一二三四五六七八九十百千两]+)[章节话回]");

    private NovelBookKeys() {
    }

    /** 归一化书名：去空白/标点/噪声词/前导零，转小写；空串返回 null。 */
    public static String normalizeTitle(String title) {
        if (title == null) {
            return null;
        }
        String value = title.toLowerCase(Locale.ROOT);
        value = WHITESPACE.matcher(value).replaceAll("");
        value = PUNCTUATION.matcher(value).replaceAll("");
        value = NOISE_WORDS.matcher(value).replaceAll("");
        value = LEADING_ZERO.matcher(value).replaceAll("第$1");
        value = value.trim();
        return value.isEmpty() ? null : value;
    }

    /** 归一化作者：去空白、转小写；空串返回 null。 */
    public static String normalizeAuthor(String author) {
        if (author == null) {
            return null;
        }
        String value = WHITESPACE.matcher(author.toLowerCase(Locale.ROOT)).replaceAll("").trim();
        return value.isEmpty() ? null : value;
    }

    /** 书身份；书名或作者为空时返回 null。 */
    public static String bookKey(String title, String author) {
        String normalizedAuthor = normalizeAuthor(author);
        if (normalizedAuthor == null) {
            return null;
        }
        String normalizedTitle = normalizeTitle(title);
        if (normalizedTitle == null) {
            return null;
        }
        return normalizedTitle + SEPARATOR + normalizedAuthor;
    }

    /**
     * 章节匹配键：优先用「去掉章号前缀后的标题」；标题只有章号时退回 {@code no:N}。
     * 标题与章号都不可用时返回 null。
     */
    public static String chapterKey(String title, Integer chapterNo) {
        String normalized = normalizeTitle(title);
        if (normalized != null) {
            String stripped = CHAPTER_PREFIX.matcher(normalized).replaceAll("");
            stripped = stripped.replaceAll("^[-—_:：]+", "").trim();
            if (!stripped.isEmpty() && !CHAPTER_NO_ONLY.matcher(stripped).matches()) {
                return stripped;
            }
        }
        if (chapterNo == null || chapterNo <= 0) {
            return null;
        }
        return "no:" + chapterNo;
    }

    /** 从标题解析章号（支持中文数字）；解析不到返回 0。 */
    public static int chapterNumber(String title) {
        if (title == null) {
            return 0;
        }
        Matcher matcher = CHAPTER_NO_IN_TITLE.matcher(title);
        if (!matcher.find()) {
            return 0;
        }
        return parseNumber(matcher.group(1));
    }

    /** 中文/阿拉伯数字解析；无法解析返回 0。 */
    public static int parseNumber(String raw) {
        if (raw == null || raw.isBlank()) {
            return 0;
        }
        String text = raw.trim();
        try {
            return Integer.parseInt(text);
        } catch (NumberFormatException ignored) {
            // 继续按中文数字解析
        }
        int total = 0;
        int section = 0;
        int number = 0;
        for (char ch : text.toCharArray()) {
            switch (ch) {
                case '十' -> {
                    section += (number == 0 ? 1 : number) * 10;
                    number = 0;
                }
                case '百' -> {
                    section += (number == 0 ? 1 : number) * 100;
                    number = 0;
                }
                case '千' -> {
                    section += (number == 0 ? 1 : number) * 1000;
                    number = 0;
                }
                case '万' -> {
                    total += (section + number) * 10000;
                    section = 0;
                    number = 0;
                }
                default -> {
                    int digit = digitOf(ch);
                    if (digit < 0) {
                        return 0;
                    }
                    number = digit;
                }
            }
        }
        return total + section + number;
    }

    private static int digitOf(char ch) {
        return switch (ch) {
            case '零' -> 0;
            case '一' -> 1;
            case '二', '两' -> 2;
            case '三' -> 3;
            case '四' -> 4;
            case '五' -> 5;
            case '六' -> 6;
            case '七' -> 7;
            case '八' -> 8;
            case '九' -> 9;
            default -> -1;
        };
    }
}
