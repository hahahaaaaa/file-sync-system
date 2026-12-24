package com.synccloud.filesync.service.novel;

import com.synccloud.filesync.entity.NovelChapter;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 合集切分（需求 #1）的标记判定测试。
 *
 * <p>线上 `1-6章` 的坑：正文里有「第2章「核酸，流程都熟了。」」这种对话引用，
 * 宽松规则会识别成 9 个标记（实际 6 个），切段错位后匹配度从 1.000 掉到 0.047。</p>
 */
class CollectionSplitterTest {

    private final CollectionSplitter splitter = new CollectionSplitter(null, null, null, null);

    @Test
    void automaticSplitRejectsIncompleteRangesEmptyChaptersAndDiscontinuousMarkers() {
        NovelChapter parent = collection("原文");
        parent.setContentState("READY");
        splitter.splitIncoming(parent, "第1章\n正文\n第2章\n正文");
        parent.setTitle("1-2章");
        splitter.splitIncoming(parent, "第1章\n正文\n第2章\n");
        splitter.splitIncoming(parent, "第1章\n正文\n第2章\n正文\n第4章\n正文");
        assertEquals(null, parent.getMergedIntoId());
        assertEquals("原文", parent.getContentText());
    }

    @Test
    void previewDoesNotWriteOrMatchParentAsPartOfItself() {
        var repo = org.mockito.Mockito.mock(com.synccloud.filesync.repository.NovelChapterRepository.class);
        var reader = org.mockito.Mockito.mock(com.synccloud.filesync.service.NovelContentReadService.class);
        var parent = collection("第1章\n原文一\n第2章\n原文二");
        parent.setTitle("1-2章");
        parent.setContentState("READY");
        org.mockito.Mockito.when(reader.rawChapterText(parent)).thenReturn(parent.getContentText());
        org.mockito.Mockito.when(repo.findByArticleIdOrderByChapterNoAsc(1L)).thenReturn(List.of(parent));
        var preview = new CollectionSplitter(repo, reader, null, null).split(1L, true);
        assertEquals(2, preview.created());
        assertEquals(null, parent.getMergedIntoId());
        org.mockito.Mockito.verify(repo, org.mockito.Mockito.never()).save(org.mockito.Mockito.any());
    }

    private static NovelChapter collection(String text) {
        return NovelChapter.builder()
                .id(1L).articleId(1L).sourceSite("pixiv").sourceSeq(2)
                .chapterNo(2).title("1-6章").contentText(text).build();
    }

    @Test
    void splitsByStrictMarkers() {
        String text = String.join("\n",
                "前言：节奏很慢，慢热向。",
                "",
                "\u3000\u3000\u3000\u3000第01章：封了",
                "",
                "正文一。",
                "",
                "\u3000\u3000\u3000\u3000第02章：接龙",
                "",
                "正文二。",
                "",
                "\u3000\u3000\u3000\u3000第03章：保供包",
                "",
                "正文三。");

        List<CollectionSplitter.Segment> segments = splitter.splitSegments(collection(text));

        assertEquals(3, segments.size());
        assertEquals(1, segments.get(0).chapterNo());
        assertEquals("第1章 封了", segments.get(0).title());
        assertTrue(segments.get(0).text().contains("正文一"));
        assertTrue(segments.get(2).text().contains("正文三"));
    }

    @Test
    void ignoresDialogueThatLooksLikeMarker() {
        String text = String.join("\n",
                "\u3000\u3000第01章：封了",
                "",
                "她说：",
                "第2章「核酸，流程都熟了。」",
                "然后没了。",
                "",
                "\u3000\u3000第02章：接龙",
                "",
                "正文二。");

        List<CollectionSplitter.Segment> segments = splitter.splitSegments(collection(text));

        // 对话行里的「第2章「…」」标题带引号 → 被过滤；只剩 2 个真标记
        assertEquals(2, segments.size(), "应只识别 2 个真标记，实际 " + segments.size());
        assertEquals(2, segments.get(1).chapterNo());
    }

    @Test
    void singleMarkerIsNotACollection() {
        String text = String.join("\n", "\u3000\u3000第01章：封了", "", "正文一。");
        assertTrue(splitter.splitSegments(collection(text)).isEmpty());
    }

    @Test
    void nonConsecutiveMarkersTakeLongestRun() {
        String text = String.join("\n",
                "\u3000\u3000第01章：一", "", "A", "",
                "\u3000\u3000第02章：二", "", "B", "",
                "\u3000\u3000第09章：九", "", "C");
        List<CollectionSplitter.Segment> segments = splitter.splitSegments(collection(text));

        // 最长连续段是 1,2
        assertEquals(2, segments.size());
        assertEquals(2, segments.get(1).chapterNo());
    }

    @Test
    void parsesChineseNumerals() {
        String text = String.join("\n",
                "\u3000\u3000第一百二十章 甲", "", "A", "",
                "\u3000\u3000第一百二十一章 乙", "", "B");
        List<CollectionSplitter.Segment> segments = splitter.splitSegments(collection(text));

        assertEquals(2, segments.size());
        assertEquals(120, segments.get(0).chapterNo());
        assertEquals(121, segments.get(1).chapterNo());
    }
}
