package com.synccloud.filesync.reader.service;

import com.synccloud.filesync.reader.spi.BookSourceRecord;
import com.synccloud.filesync.reader.spi.BookSourceStore;
import com.synccloud.filesync.service.CrawlerReadProxyProvider;
import io.legado.app.bridge.ReaderEngineFacade;
import io.legado.app.bridge.ReaderExtraFacade;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * G33 调试 SSE：SseEmitter + DebugSink SPI。
 *
 * DebugSink 是可替换的日志出口（当前实现为 SSE），内核 Debugger 每产生一条日志
 * 就实时回调一次；调试任务在独立线程池执行，不占用 Tomcat 线程，断连/完成时清理 emitter。
 * A8：不做鉴权、仅内网使用。
 */
@Slf4j
@Service
public class ReaderDebugService {

    /** 日志出口 SPI，后续可换成 WebSocket / 文件 / 指标采集而不改调试执行逻辑。 */
    public interface DebugSink {
        void onLog(String line);

        void onDone(String status);
    }

    private final ConcurrentHashMap<String, SseEmitter> emitters = new ConcurrentHashMap<>();
    private final BookSourceStore store;
    private final CrawlerReadProxyProvider proxyProvider;
    private final ExecutorService executor;

    public ReaderDebugService(BookSourceStore store, CrawlerReadProxyProvider proxyProvider) {
        this.store = store;
        this.proxyProvider = proxyProvider;
        this.executor = Executors.newFixedThreadPool(2, runnable -> {
            Thread thread = new Thread(runnable, "reader-debug-" + System.nanoTime());
            thread.setDaemon(false);
            return thread;
        });
    }

    public SseEmitter subscribe(String sessionId) {
        SseEmitter emitter = new SseEmitter(10 * 60 * 1000L);
        SseEmitter previous = emitters.put(sessionId, emitter);
        if (previous != null) {
            try {
                previous.complete();
            } catch (Exception ignored) {
            }
        }
        emitter.onCompletion(() -> emitters.remove(sessionId, emitter));
        emitter.onTimeout(() -> emitters.remove(sessionId, emitter));
        emitter.onError(ex -> emitters.remove(sessionId, emitter));
        send(sessionId, emitter, "ready", "调试会话已就绪");
        return emitter;
    }

    /** 启动一次调试；日志通过 SSE 实时推送，返回 STARTED 表示已提交到调试线程池。 */
    public String run(String sessionId, Long bookSourceId, String key) {
        SseEmitter emitter = emitters.get(sessionId);
        if (emitter == null) {
            throw new ReaderEngineException(ReaderEngineErrorCode.UNSUPPORTED,
                    "调试会话未建立，请先打开调试页建立 SSE 连接");
        }
        BookSourceRecord source = store.findById(bookSourceId).orElseThrow(() ->
                new ReaderEngineException(ReaderEngineErrorCode.UNSUPPORTED, "书源不存在: " + bookSourceId));
        String debugKey = (key == null || key.isBlank()) ? "测试" : key.trim();
        executor.submit(() -> execute(sessionId, emitter, source, debugKey));
        return "STARTED";
    }

    private void execute(String sessionId, SseEmitter emitter, BookSourceRecord source, String key) {
        DebugSink sink = new DebugSink() {
            @Override
            public void onLog(String line) {
                send(sessionId, emitter, "log", line);
            }

            @Override
            public void onDone(String status) {
                send(sessionId, emitter, "done", status);
                emitters.remove(sessionId, emitter);
                try {
                    emitter.complete();
                } catch (Exception ignored) {
                }
            }
        };
        try {
            sink.onLog("开始调试书源：" + (source.getName() == null ? source.getBookSourceUrl() : source.getName()));
            sink.onLog("调试键：" + key + "（URL 走详情页 / ++ 目录页 / -- 正文页 / 其它为搜索关键字）");
            String proxy = resolveProxy();
            if (proxy != null) {
                ReaderEngineFacade.setProxy(proxy);
                sink.onLog("出口代理：来源=页面代理配置（与在线阅读一致）");
            } else {
                ReaderEngineFacade.clearProxy();
                sink.onLog("出口代理：直连");
            }
            String status = ReaderExtraFacade.debugBookSource(source.getRuleJson(), key, sink::onLog);
            sink.onDone(status);
        } catch (Exception e) {
            log.warn("书源调试失败 sourceId={} err={}", source.getId(), e.getMessage());
            sink.onLog("ERROR: " + e.getMessage());
            sink.onDone("FAILED: " + e.getMessage());
        } finally {
            ReaderEngineFacade.clearProxy();
        }
    }

    /** 与 G23 一致：按 rule 站点解析页面代理，直连返回 null；不读取环境变量代理。 */
    private String resolveProxy() {
        try {
            CrawlerReadProxyProvider.ReadProxy proxy =
                    proxyProvider.resolve(CrawlerReadProxyProvider.RULE_SITE);
            if (proxy == null || proxy.server() == null || proxy.server().isBlank()) return null;
            return ReaderEngineOnlineReadService.toEngineProxy(proxy.server());
        } catch (Exception e) {
            log.warn("调试链路代理解析失败，本次直连 err={}", e.getMessage());
            return null;
        }
    }

    private void send(String sessionId, SseEmitter emitter, String event, String data) {
        try {
            emitter.send(SseEmitter.event().name(event).data(data == null ? "" : data, MediaType.TEXT_PLAIN));
        } catch (Exception e) {
            emitters.remove(sessionId, emitter);
        }
    }

    /** 当前活跃会话数，供调试页与运维核对。 */
    public Map<String, Integer> stats() {
        return Map.of("activeSessions", emitters.size());
    }

    @PreDestroy
    public void shutdown() {
        emitters.values().forEach(emitter -> {
            try {
                emitter.complete();
            } catch (Exception ignored) {
            }
        });
        emitters.clear();
        executor.shutdownNow();
    }
}
