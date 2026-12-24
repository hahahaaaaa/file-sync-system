package com.synccloud.filesync.util;

import java.util.regex.Pattern;

/**
 * 章节标题识别：TXT 导入与「重新拆分目录」共用同一套规则。
 * <p>
 * 规则原本写在 {@code NovelImportService} 里（导入 TXT 时判断一行是不是章节标题），
 * 拆分目录需要的正是同一条规则，所以抽到这里，两个场景都调这里，别再各写一份正则。
 * 章号解析复用 {@link NovelBookKeys#chapterNumber(String)}（支持中文数字）。
 */
public final class NovelChapterTitles {
    private static final Pattern TITLE_PATTERN = Pattern.compile(
            "^(序章|楔子|终章|尾声|后记|番外(?:[\\s:：、-].*)?"
                    + "|第[\\p{IsHan}零〇两一二三四五六七八九十百千万0-9]+[章节回卷集部篇](?:[\\s:：、-].*)?"
                    + "|Chapter\\s+\\d+.*"
                    + "|\\d{1,4}[\\.、]\\s*\\S.{0,80})$",
            Pattern.CASE_INSENSITIVE);

    private NovelChapterTitles() {
    }

    /** 去掉行首 markdown 井号与首尾空白。 */
    public static String cleanHeading(String line) {
        return line == null ? "" : line.strip().replaceFirst("^#{1,6}\\s+", "").strip();
    }

    /** 一行（已清洗）是否是章节标题。 */
    public static boolean isChapterTitle(String title) {
        return title != null && !title.isBlank() && TITLE_PATTERN.matcher(title).matches();
    }

    /** 标题行是否是章节标题，是则返回清洗后的标题，否则返回 null。 */
    public static String headingOf(String line) {
        String cleaned = cleanHeading(line);
        return isChapterTitle(cleaned) ? cleaned : null;
    }

    /** 从标题解析章号（中文数字可用）；解析不到返回 0。 */
    public static int chapterNumber(String title) {
        return NovelBookKeys.chapterNumber(title);
    }
}
