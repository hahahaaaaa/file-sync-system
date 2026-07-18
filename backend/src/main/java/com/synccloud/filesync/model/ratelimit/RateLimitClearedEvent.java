package com.synccloud.filesync.model.ratelimit;

import org.springframework.context.ApplicationEvent;

/**
 * 风控解除事件
 */
public class RateLimitClearedEvent extends ApplicationEvent {
    private final RateLimitKey key;

    public RateLimitClearedEvent(Object source, RateLimitKey key) {
        super(source);
        this.key = key;
    }

    public RateLimitKey getKey() {
        return key;
    }
}
