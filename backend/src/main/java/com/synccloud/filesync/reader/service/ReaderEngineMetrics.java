package com.synccloud.filesync.reader.service;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/** G25: 固定两项指标，供 prometheus.yml / grafana-dashboard.json 采集。 */
@Component
@RequiredArgsConstructor
public class ReaderEngineMetrics {

    private final MeterRegistry registry;
    private final Map<String, Timer> timers = new ConcurrentHashMap<>();
    private final Map<String, Counter> cacheHits = new ConcurrentHashMap<>();

    public void record(String bookSourceId, String stage, String outcome, long elapsedMillis) {
        String sourceTag = bookSourceId == null ? "unknown" : String.valueOf(bookSourceId);
        String key = sourceTag + "|" + stage + "|" + outcome;
        Timer timer = timers.computeIfAbsent(key, k -> Timer.builder("reader_engine_request_seconds")
                .tag("book_source_id", sourceTag).tag("stage", stage).tag("outcome", outcome)
                .description("reader 引擎四阶段耗时")
                .register(registry));
        timer.record(elapsedMillis, TimeUnit.MILLISECONDS);
    }

    public void cacheHit(String level) {
        cacheHits.computeIfAbsent(level, k -> Counter.builder("reader_engine_cache_hit_total")
                .tag("level", level).description("reader 两级缓存命中数")
                .register(registry)).increment();
    }
}
