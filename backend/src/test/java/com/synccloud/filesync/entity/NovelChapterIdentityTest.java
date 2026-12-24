package com.synccloud.filesync.entity;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 章节身份三元组的落库默认行为（需求 #1）。
 *
 * <p>关键点：排序键优先取 source_seq，绝不再用 chapter_no 兜底；
 * source_chapter_no 也不再被 chapter_no 填充（否则永远是拷贝，无法表达「源站声明的章号」）。</p>
 */
class NovelChapterIdentityTest {

    @Test
    void onCreatePrefersSourceSeqForSequenceNo() {
        NovelChapter chapter = NovelChapter.builder()
                .articleId(1L)
                .chapterNo(7)
                .sourceSeq(3)
                .title("第7章 测试")
                .build();

        chapter.onCreate();

        assertEquals(3, chapter.getSequenceNo(), "sequence_no 应取源内序号");
        assertNull(chapter.getSourceChapterNo(), "source_chapter_no 不应被 chapter_no 填充");
        assertEquals("main", chapter.getChapterRole(), "chapter_role 缺省为 main");
    }

    @Test
    void onCreateFallsBackToChapterNoWhenSourceSeqMissing() {
        NovelChapter chapter = NovelChapter.builder()
                .articleId(1L)
                .chapterNo(9)
                .title("第9章 测试")
                .build();

        chapter.onCreate();

        assertEquals(9, chapter.getSequenceNo());
        assertEquals("main", chapter.getChapterRole());
    }

    @Test
    void onCreateKeepsExplicitSequenceAndRole() {
        NovelChapter chapter = NovelChapter.builder()
                .articleId(1L)
                .chapterNo(2)
                .sourceSeq(5)
                .sequenceNo(42)
                .chapterRole("extra")
                .title("番外")
                .build();

        chapter.onCreate();

        assertEquals(42, chapter.getSequenceNo(), "显式 sequence_no 不应被覆盖");
        assertEquals("extra", chapter.getChapterRole(), "显式角色不应被覆盖");
    }
}
