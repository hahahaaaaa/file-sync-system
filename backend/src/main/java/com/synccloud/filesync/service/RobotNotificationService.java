package com.synccloud.filesync.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.entity.NotificationRobotConfig;
import com.synccloud.filesync.repository.NotificationRobotConfigRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.*;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.*;

@Service
@Slf4j
@RequiredArgsConstructor
public class RobotNotificationService {
    private final NotificationRobotConfigRepository repository;
    private final LogStreamService logStreamService;
    private final RestTemplate restTemplate = new RestTemplate();
    private final ObjectMapper objectMapper = new ObjectMapper();

    public List<NotificationRobotConfig> findAll() {
        return repository.findAll();
    }

    public Optional<NotificationRobotConfig> findById(Long id) {
        return repository.findById(id);
    }

    public NotificationRobotConfig save(NotificationRobotConfig config) {
        return repository.save(config);
    }

    public void delete(Long id) {
        repository.deleteById(id);
    }

    public boolean testConnection(Long id) {
        Optional<NotificationRobotConfig> configOpt = repository.findById(id);
        if (configOpt.isEmpty()) return false;
        
        return sendNotification(configOpt.get(), "测试通知", "这是一条测试消息，用于验证机器人配置是否正确。");
    }

    public void notifyAllEnabled(String title, String message) {
        notifyAllEnabled(title, message, null);
    }

    public void notifyAllEnabled(String title, String message, Map<String, Object> extra) {
        List<NotificationRobotConfig> configs = repository.findByEnabledTrue();
        for (NotificationRobotConfig config : configs) {
            if (isInNotifyTime(config)) {
                if (checkNotifyInterval(config)) {
                    sendNotification(config, title, message, extra);
                    config.setLastNotifyTime(LocalDateTime.now());
                    repository.save(config);
                }
            }
        }
    }

    public void notifyByType(NotificationRobotConfig.RobotType type, String title, String message) {
        List<NotificationRobotConfig> configs = repository.findByType(type);
        for (NotificationRobotConfig config : configs) {
            if (Boolean.TRUE.equals(config.getEnabled()) && isInNotifyTime(config)) {
                if (checkNotifyInterval(config)) {
                    sendNotification(config, title, message);
                    config.setLastNotifyTime(LocalDateTime.now());
                    repository.save(config);
                }
            }
        }
    }

    private boolean isInNotifyTime(NotificationRobotConfig config) {
        LocalTime start = config.getNotifyStartTime();
        LocalTime end = config.getNotifyEndTime();
        
        if (start == null || end == null) return true;
        
        LocalTime now = LocalTime.now();
        if (start.isBefore(end)) {
            return !now.isBefore(start) && !now.isAfter(end);
        } else {
            return !now.isBefore(start) || !now.isAfter(end);
        }
    }

    private boolean checkNotifyInterval(NotificationRobotConfig config) {
        LocalDateTime lastNotify = config.getLastNotifyTime();
        if (lastNotify == null) return true;
        
        Integer intervalMinutes = config.getNotifyIntervalMinutes();
        if (intervalMinutes == null || intervalMinutes <= 0) return true;
        
        LocalDateTime nextNotifyTime = lastNotify.plusMinutes(intervalMinutes);
        return LocalDateTime.now().isAfter(nextNotifyTime);
    }

    public boolean sendNotification(NotificationRobotConfig config, String title, String message) {
        return sendNotification(config, title, message, null);
    }

    public boolean sendNotification(NotificationRobotConfig config, String title, String message, Map<String, Object> extra) {
        try {
            switch (config.getType()) {
                case FEISHU:
                    return sendFeishuNotification(config, title, message, extra);
                case DINGTALK:
                    return sendDingTalkNotification(config, title, message, extra);
                case QQ:
                    return sendQQNotification(config, title, message, extra);
                default:
                    log.warn("未知的机器人类型: {}", config.getType());
                    return false;
            }
        } catch (Exception e) {
            logStreamService.error("RobotNotificationService", 
                    "发送通知失败: " + e.getMessage(),
                    e.getStackTrace() != null && e.getStackTrace().length > 0 ?
                            Arrays.toString(Arrays.copyOf(e.getStackTrace(), 3)) : null,
                    Map.of("robotId", config.getId(), "robotName", config.getName()));
            return false;
        }
    }

    private boolean sendFeishuNotification(NotificationRobotConfig config, String title, String message, Map<String, Object> extra) {
        try {
            String url = config.getWebhookUrl();
            String secret = config.getSecret();
            
            if (secret != null && !secret.isEmpty()) {
                long timestamp = System.currentTimeMillis() / 1000;
                String sign = generateFeishuSign(timestamp, secret);
                url = url + "&timestamp=" + timestamp + "&sign=" + sign;
            }

            Map<String, Object> body = new LinkedHashMap<>();
            body.put("msg_type", "interactive");
            body.put("card", buildFeishuCard(title, message));

            return sendHttpRequest(url, body);
        } catch (Exception e) {
            log.error("飞书通知发送失败: {}", e.getMessage());
            return false;
        }
    }

    private Map<String, Object> buildFeishuCard(String title, String message) {
        String markdown = message != null ? message : "";
        return Map.of(
                "header", Map.of(
                        "title", Map.of(
                                "tag", "plain_text",
                                "content", safeText(title)
                        )
                ),
                "elements", List.of(
                        Map.of(
                                "tag", "markdown",
                                "content", markdown
                        )
                )
        );
    }

    private String safeText(String s) {
        return s == null ? "" : s.trim();
    }

    private boolean sendDingTalkNotification(NotificationRobotConfig config, String title, String message, Map<String, Object> extra) {
        try {
            String url = config.getWebhookUrl();
            String secret = config.getSecret();
            
            if (secret != null && !secret.isEmpty()) {
                long timestamp = System.currentTimeMillis();
                String sign = generateDingTalkSign(timestamp, secret);
                url = url + "&timestamp=" + timestamp + "&sign=" + URLEncoder.encode(sign, StandardCharsets.UTF_8);
            }

            Map<String, Object> markdown = new LinkedHashMap<>();
            markdown.put("title", title);
            markdown.put("text", "### " + title + "\n\n" + message);

            Map<String, Object> body = new LinkedHashMap<>();
            body.put("msgtype", "markdown");
            body.put("markdown", markdown);

            return sendHttpRequest(url, body);
        } catch (Exception e) {
            log.error("钉钉通知发送失败: {}", e.getMessage());
            return false;
        }
    }

    private boolean sendQQNotification(NotificationRobotConfig config, String title, String message, Map<String, Object> extra) {
        try {
            String url = config.getWebhookUrl();

            Map<String, Object> body = new LinkedHashMap<>();
            body.put("message", title + "\n" + message);

            return sendHttpRequest(url, body);
        } catch (Exception e) {
            log.error("QQ通知发送失败: {}", e.getMessage());
            return false;
        }
    }

    private boolean sendHttpRequest(String url, Map<String, Object> body) {
        try {
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            
            String jsonBody = objectMapper.writeValueAsString(body);
            HttpEntity<String> request = new HttpEntity<>(jsonBody, headers);
            
            ResponseEntity<String> response = restTemplate.postForEntity(url, request, String.class);
            
            if (response.getStatusCode().is2xxSuccessful()) {
                logStreamService.info("RobotNotificationService", "机器人通知发送成功",
                        Map.of("url", url.substring(0, Math.min(url.length(), 50)) + "..."));
                return true;
            } else {
                log.warn("机器人通知发送失败: {}", response.getStatusCode());
                return false;
            }
        } catch (Exception e) {
            log.error("HTTP请求失败: {}", e.getMessage());
            return false;
        }
    }

    private String generateFeishuSign(long timestamp, String secret) throws Exception {
        String stringToSign = timestamp + "\n" + secret;
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(stringToSign.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        byte[] signData = mac.doFinal(new byte[]{});
        return Base64.getEncoder().encodeToString(signData);
    }

    private String generateDingTalkSign(long timestamp, String secret) throws Exception {
        String stringToSign = timestamp + "\n" + secret;
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        byte[] signData = mac.doFinal(stringToSign.getBytes(StandardCharsets.UTF_8));
        return URLEncoder.encode(Base64.getEncoder().encodeToString(signData), StandardCharsets.UTF_8);
    }

    private static class URLEncoder {
        public static String encode(String s, java.nio.charset.Charset charset) {
            return java.net.URLEncoder.encode(s, charset);
        }
    }
}
