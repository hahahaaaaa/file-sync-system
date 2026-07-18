package com.synccloud.filesync.service;

import com.synccloud.filesync.entity.ReaderConnectionConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ReaderSyncEventConsumerTest {

    @Mock
    private StringRedisTemplate redisTemplate;
    @Mock
    private ReaderConfigService configService;
    @Mock
    private ReaderSyncService syncService;

    @Test
    void shouldSyncCreatedArticleWhenNewNovelAutoPushEnabled() {
        when(configService.getConfig()).thenReturn(Optional.of(config(true, true, false)));

        ReaderSyncEventConsumer consumer = createConsumer();

        assertTrue(consumer.shouldSync("ARTICLE_CREATED"));
    }

    @Test
    void shouldSkipCreatedArticleWhenNewNovelAutoPushDisabled() {
        when(configService.getConfig()).thenReturn(Optional.of(config(true, false, true)));

        ReaderSyncEventConsumer consumer = createConsumer();

        assertFalse(consumer.shouldSync("ARTICLE_CREATED"));
    }

    @Test
    void shouldSyncChapterEventWhenChapterUpdateAutoPushEnabled() {
        when(configService.getConfig()).thenReturn(Optional.of(config(true, false, true)));

        ReaderSyncEventConsumer consumer = createConsumer();

        assertTrue(consumer.shouldSync("CHAPTER_CREATED"));
    }

    @Test
    void shouldSkipEventsWhenReaderDisabled() {
        when(configService.getConfig()).thenReturn(Optional.of(config(false, true, true)));

        ReaderSyncEventConsumer consumer = createConsumer();

        assertFalse(consumer.shouldSync("ARTICLE_CREATED"));
        assertFalse(consumer.shouldSync("CHAPTER_CREATED"));
    }

    @Test
    void pollEventsShouldNotTouchRedisWhenReaderDisabled() {
        when(configService.isEnabled()).thenReturn(false);

        ReaderSyncEventConsumer consumer = createConsumer();

        consumer.pollEvents();

        verifyNoInteractions(redisTemplate, syncService);
    }

    private ReaderSyncEventConsumer createConsumer() {
        return new ReaderSyncEventConsumer(redisTemplate, configService, syncService, Runnable::run);
    }

    private ReaderConnectionConfig config(boolean enabled,
                                          boolean autoPushNewNovel,
                                          boolean autoPushChapterUpdate) {
        return ReaderConnectionConfig.builder()
                .enabled(enabled)
                .readerBaseUrl("http://reader.test")
                .autoPushNewNovel(autoPushNewNovel)
                .autoPushChapterUpdate(autoPushChapterUpdate)
                .build();
    }
}
