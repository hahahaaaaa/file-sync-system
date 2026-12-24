package com.synccloud.filesync.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 额度实时推送：复用现有 STOMP over WebSocket（/topic/quota/{siteCode}），零新增依赖。
 * 消息丢失由前端定时重拉兜底（F6.1）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class QuotaPushService {

    private final SimpMessagingTemplate messagingTemplate;

    public void push(String siteCode, Map<String, Object> snapshot) {
        if (siteCode == null || siteCode.isBlank()) {
            return;
        }
        try {
            Map<String, Object> payload = new LinkedHashMap<>(snapshot);
            payload.putIfAbsent("timestamp", Instant.now().toString());
            messagingTemplate.convertAndSend("/topic/quota/" + siteCode, payload);
        } catch (Exception e) {
            log.warn("额度推送失败 site={}: {}", siteCode, e.getMessage());
        }
    }
}
