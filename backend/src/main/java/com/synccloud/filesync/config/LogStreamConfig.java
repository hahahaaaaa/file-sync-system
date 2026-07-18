package com.synccloud.filesync.config;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import com.synccloud.filesync.service.LogStreamService;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Configuration;

@Configuration
@RequiredArgsConstructor
public class LogStreamConfig {
    private final LogStreamService logStreamService;

    @PostConstruct
    public void registerLogAppender() {
        LoggerContext context = (LoggerContext) LoggerFactory.getILoggerFactory();
        Logger root = context.getLogger(Logger.ROOT_LOGGER_NAME);
        if (root.getAppender("websocketLog") != null) return;
        WebSocketLogAppender appender = new WebSocketLogAppender(logStreamService);
        appender.setContext(context);
        appender.setName("websocketLog");
        appender.start();
        root.addAppender(appender);
    }
}
