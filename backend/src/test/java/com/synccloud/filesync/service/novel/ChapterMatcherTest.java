package com.synccloud.filesync.service.novel;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 判重算法（需求 #1）的纯函数测试：折叠 + 字二元组 Dice。
 *
 * <p>关键样本取自线上实测：同一章 uaa 用 {@code “”}/{@code …………}，pixiv 用 {@code 「」}/{@code ■}，
 * 折叠后必须高度相似；无关章节必须显著低于阈值。</p>
 */
class ChapterMatcherTest {

    private static final String UAA_TEXT =
            "四月七号，傍晚。耳机里副本打到老三，队里正喊开技能，桌角的手机震了一下。"
            + "她看着数字说：“这天儿，比前两天暖和点了。”“嗯。”到家我嗓子眼发干，先灌了半缸子水。";

    private static final String PIXIV_TEXT =
            "四月七号，傍晚。耳机里副本打到老三，队里正喊开技能，桌角的手机震了一下。"
            + "她看着数字说：「这天儿，比前两天暖和点了。」「嗯。」到家我嗓子眼发干，先灌了半缸子水。";

    private static final String OTHER_TEXT =
            "张春林懊恼的将昨夜射了满满一堆精液的裤头偷偷的拿出来清洗他只能不穿内裤出门了"
            + "没曾想他都混到这个年龄了竟然还会梦遗不过想一想白天受到那么大的刺激也就释然了";

    @Test
    void foldDropsPunctuationAndWhitespace() {
        assertEquals("第1章封了", ChapterMatcher.fold("第1章 封了"));
        assertEquals("abc123", ChapterMatcher.fold("a b\tc\n1,2 3！"));
        assertEquals("", ChapterMatcher.fold(null));
    }

    @Test
    void diceShouldIgnoreQuoteStyle() {
        String a = ChapterMatcher.fold(UAA_TEXT);
        String b = ChapterMatcher.fold(PIXIV_TEXT);
        double score = ChapterMatcher.dice(a, b);
        assertEquals(1.0, score, 0.001, "只差标点风格时应为 1.0");
    }

    @Test
    void diceShouldRejectUnrelatedChapter() {
        double score = ChapterMatcher.dice(ChapterMatcher.fold(UAA_TEXT), ChapterMatcher.fold(OTHER_TEXT));
        assertTrue(score < ChapterMatcher.DICE_SUSPECT, "无关章节必须低于疑似阈值，实际 " + score);
    }

    @Test
    void diceIsSymmetric() {
        String a = ChapterMatcher.fold(UAA_TEXT);
        String b = ChapterMatcher.fold(PIXIV_TEXT + "后面多了半句。");
        assertEquals(ChapterMatcher.dice(a, b), ChapterMatcher.dice(b, a), 1e-9);
    }

    @Test
    void diceHandlesTinyInput() {
        assertEquals(0.0, ChapterMatcher.dice("", "abc"));
        assertEquals(0.0, ChapterMatcher.dice("a", "abc"));
    }

    @Test
    void sitePriorityPrefersUaaThenPixiv() {
        assertTrue(ChapterMatcher.sitePriority("uaa") < ChapterMatcher.sitePriority("pixiv"));
        assertTrue(ChapterMatcher.sitePriority("pixiv") < ChapterMatcher.sitePriority("unknownsite"));
    }
}
