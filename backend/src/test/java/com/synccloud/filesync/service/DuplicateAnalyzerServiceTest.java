package com.synccloud.filesync.service;

import com.synccloud.filesync.config.DuplicateProperties;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DuplicateAnalyzerServiceTest {

    private final DuplicateAnalyzerService analyzer = new DuplicateAnalyzerService(new DuplicateProperties());

    @Test
    void recommendationShouldPreferNumberSuffixBeforeSize() {
        Map<String, Object> pureCode = Map.of("fid", "4", "fn", "ABC-123.mkv", "fs", 500L);
        Map<String, Object> uncensored = Map.of("fid", "3", "fn", "ABC-123-UC.mkv", "fs", 100L);
        Map<String, Object> censored = Map.of("fid", "2", "fn", "ABC-123-C.mkv", "fs", 900L);
        Map<String, Object> user = Map.of("fid", "1", "fn", "ABC-123-U.mkv", "fs", 800L);

        assertEquals("3", analyzer.chooseRecommendedFile(List.of(pureCode, censored, user, uncensored)).get("fid"));
    }

    @Test
    void recommendationShouldUseStableIdWhenPriorityAndSizeMatch() {
        Map<String, Object> first = Map.of("fid", "b", "fn", "ABC-123-UC.mkv", "fs", 100L);
        Map<String, Object> second = Map.of("fid", "a", "fn", "ABC-123-UC.mp4", "fs", 100L);

        assertEquals("a", analyzer.chooseRecommendedFile(List.of(first, second)).get("fid"));
    }
}
