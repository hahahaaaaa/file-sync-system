package com.synccloud.filesync.service;

import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class LogStreamService {
    private final SimpMessagingTemplate messagingTemplate;
    private final ElasticsearchLogService elasticsearchLogService;
    private final Deque<LogEvent> buffer = new ArrayDeque<>();
    private final Object lock = new Object();
    private int maxSize = 500;

    public void publish(LogEvent event) {
        if (event == null) return;
        synchronized (lock) {
            buffer.addLast(event);
            while (buffer.size() > maxSize) {
                buffer.removeFirst();
            }
        }
        messagingTemplate.convertAndSend("/topic/system-logs", event);

        if (elasticsearchLogService.isEnabled()) {
            elasticsearchLogService.log(
                    event.getLevel(),
                    event.getLogger(),
                    event.getMessage(),
                    event.getThread(),
                    event.getStackTrace(),
                    event.getExtra()
            );
        }
    }

    public void publish(String level, String logger, String message, Map<String, Object> extra) {
        LogEvent event = new LogEvent();
        event.setTimestamp(System.currentTimeMillis());
        event.setLevel(level);
        event.setLogger(logger);
        event.setMessage(message);
        event.setThread(Thread.currentThread().getName());
        event.setExtra(extra);
        publish(event);
    }

    public void info(String logger, String message) {
        publish("INFO", logger, message, null);
    }

    public void info(String logger, String message, Map<String, Object> extra) {
        publish("INFO", logger, message, extra);
    }

    public void warn(String logger, String message) {
        publish("WARN", logger, message, null);
    }

    public void warn(String logger, String message, Map<String, Object> extra) {
        publish("WARN", logger, message, extra);
    }

    public void error(String logger, String message) {
        publish("ERROR", logger, message, null);
    }

    public void error(String logger, String message, Map<String, Object> extra) {
        publish("ERROR", logger, message, extra);
    }

    public void error(String logger, String message, String stackTrace) {
        LogEvent event = new LogEvent();
        event.setTimestamp(System.currentTimeMillis());
        event.setLevel("ERROR");
        event.setLogger(logger);
        event.setMessage(message);
        event.setThread(Thread.currentThread().getName());
        event.setStackTrace(stackTrace);
        publish(event);
    }

    public void error(String logger, String message, String stackTrace, Map<String, Object> extra) {
        LogEvent event = new LogEvent();
        event.setTimestamp(System.currentTimeMillis());
        event.setLevel("ERROR");
        event.setLogger(logger);
        event.setMessage(message);
        event.setThread(Thread.currentThread().getName());
        event.setStackTrace(stackTrace);
        event.setExtra(extra);
        publish(event);
    }

    public List<LogEvent> recent(int limit) {
        int size;
        List<LogEvent> snapshot;
        synchronized (lock) {
            size = buffer.size();
            snapshot = new ArrayList<>(buffer);
        }
        if (limit <= 0 || limit >= size) return snapshot;
        return snapshot.subList(size - limit, size);
    }

    @Data
    public static class LogEvent {
        private long timestamp;
        private String level;
        private String logger;
        private String thread;
        private String message;
        private String stackTrace;
        private Map<String, Object> extra;

        public Map<String, Object> getExtra() {
            return extra != null ? extra : new HashMap<>();
        }
    }
}
