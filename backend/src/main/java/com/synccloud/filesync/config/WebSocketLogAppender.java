package com.synccloud.filesync.config;

import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.AppenderBase;
import com.synccloud.filesync.service.LogStreamService;

public class WebSocketLogAppender extends AppenderBase<ILoggingEvent> {
    private final LogStreamService logStreamService;

    public WebSocketLogAppender(LogStreamService logStreamService) {
        this.logStreamService = logStreamService;
    }

    @Override
    protected void append(ILoggingEvent event) {
        if (event == null || logStreamService == null) return;
        LogStreamService.LogEvent logEvent = new LogStreamService.LogEvent();
        logEvent.setTimestamp(event.getTimeStamp());
        logEvent.setLevel(event.getLevel() != null ? event.getLevel().toString() : null);
        logEvent.setLogger(event.getLoggerName());
        logEvent.setThread(event.getThreadName());
        String message = event.getFormattedMessage();
        if (message != null && message.length() > 2000) {
            message = message.substring(0, 2000);
        }
        logEvent.setMessage(message);
        String stack = event.getThrowableProxy() != null ? ThrowableProxyUtil.asString(event.getThrowableProxy()) : null;
        if (stack != null && stack.length() > 4000) {
            stack = stack.substring(0, 4000);
        }
        logEvent.setStackTrace(stack);
        logStreamService.publish(logEvent);
    }
}
