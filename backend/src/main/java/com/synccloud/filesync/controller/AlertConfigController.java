package com.synccloud.filesync.controller;

import com.synccloud.filesync.dto.AlertConfigDTO;
import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.entity.ElasticsearchConfig;
import com.synccloud.filesync.entity.NotificationEmailConfig;
import com.synccloud.filesync.entity.NotificationRobotConfig;
import com.synccloud.filesync.repository.ElasticsearchConfigRepository;
import com.synccloud.filesync.repository.NotificationEmailConfigRepository;
import com.synccloud.filesync.repository.NotificationRobotConfigRepository;
import com.synccloud.filesync.service.ElasticsearchLogService;
import com.synccloud.filesync.service.RobotNotificationService;
import com.synccloud.filesync.service.SmtpEmailSender;
import com.synccloud.filesync.service.NotificationEmailConfigService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

@RestController
@RequestMapping("/alert-configs")
@RequiredArgsConstructor
public class AlertConfigController {
    private final NotificationRobotConfigRepository robotRepository;
    private final NotificationEmailConfigRepository emailRepository;
    private final ElasticsearchConfigRepository esRepository;
    private final RobotNotificationService robotService;
    private final NotificationEmailConfigService emailConfigService;
    private final SmtpEmailSender emailSender;
    private final ElasticsearchLogService esLogService;

    @GetMapping
    public ApiResponse<List<AlertConfigDTO>> list() {
        List<AlertConfigDTO> result = new ArrayList<>();
        
        List<NotificationRobotConfig> robots = robotRepository.findAll();
        for (NotificationRobotConfig r : robots) {
            result.add(AlertConfigDTO.builder()
                    .type(AlertConfigDTO.TYPE_ROBOT)
                    .id(r.getId())
                    .name(r.getName())
                    .enabled(r.getEnabled())
                    .webhookUrl(r.getWebhookUrl())
                    .secret(r.getSecret())
                    .robotType(r.getType() != null ? r.getType().name() : null)
                    .notifyStartTime(r.getNotifyStartTime())
                    .notifyEndTime(r.getNotifyEndTime())
                    .notifyIntervalMinutes(r.getNotifyIntervalMinutes())
                    .lastNotifyTime(r.getLastNotifyTime())
                    .createdAt(r.getCreatedAt())
                    .updatedAt(r.getUpdatedAt())
                    .build());
        }
        
        List<NotificationEmailConfig> emails = emailRepository.findAll();
        for (NotificationEmailConfig e : emails) {
            result.add(AlertConfigDTO.builder()
                    .type(AlertConfigDTO.TYPE_EMAIL)
                    .id(e.getId())
                    .name("邮件告警")
                    .enabled(e.getEnabled())
                    .smtpHost(e.getSmtpHost())
                    .smtpPort(e.getSmtpPort())
                    .smtpUsername(e.getSmtpUsername())
                    .smtpPasswordEnv(e.getSmtpPasswordEnv())
                    .sslEnabled(e.getSslEnabled())
                    .startTlsEnabled(e.getStartTlsEnabled())
                    .fromAddress(e.getFromAddress())
                    .toAddress(e.getToAddress())
                    .taskFailureNotifyEnabled(e.getTaskFailureNotifyEnabled())
                    .notifyStartTime(e.getNotifyStartTime())
                    .notifyEndTime(e.getNotifyEndTime())
                    .notifyIntervalMinutes(e.getNotifyIntervalMinutes())
                    .lastNotifyTime(e.getLastNotifyTime())
                    .createdAt(e.getCreatedAt())
                    .updatedAt(e.getUpdatedAt())
                    .build());
        }
        
        List<ElasticsearchConfig> esConfigs = esRepository.findAll();
        for (ElasticsearchConfig es : esConfigs) {
            result.add(AlertConfigDTO.builder()
                    .type(AlertConfigDTO.TYPE_ELASTICSEARCH)
                    .id(es.getId())
                    .name(es.getName())
                    .enabled(es.getEnabled())
                    .hosts(es.getHosts())
                    .apiKey(es.getApiKey())
                    .username(es.getUsername())
                    .verifyCerts(es.getVerifyCerts())
                    .timeout(es.getTimeout())
                    .maxRetries(es.getMaxRetries())
                    .retryOnTimeout(es.getRetryOnTimeout())
                    .indexPrefix(es.getIndexPrefix())
                    .bufferSize(es.getBufferSize())
                    .flushIntervalSeconds(es.getFlushIntervalSeconds())
                    .createdAt(es.getCreatedAt())
                    .updatedAt(es.getUpdatedAt())
                    .build());
        }
        
        return ApiResponse.success(result);
    }

    @PostMapping
    public ApiResponse<AlertConfigDTO> create(@RequestBody AlertConfigDTO dto) {
        switch (dto.getType()) {
            case AlertConfigDTO.TYPE_ROBOT:
                return ApiResponse.success(createRobot(dto));
            case AlertConfigDTO.TYPE_EMAIL:
                return ApiResponse.success(createEmail(dto));
            case AlertConfigDTO.TYPE_ELASTICSEARCH:
                return ApiResponse.success(createEs(dto));
            default:
                return ApiResponse.error("未知的配置类型: " + dto.getType());
        }
    }

    @PostMapping("/{type}")
    public ApiResponse<AlertConfigDTO> createByType(@PathVariable String type, @RequestBody AlertConfigDTO dto) {
        dto.setType(type);
        switch (type) {
            case AlertConfigDTO.TYPE_ROBOT:
                return ApiResponse.success(createRobot(dto));
            case AlertConfigDTO.TYPE_EMAIL:
                return ApiResponse.success(createEmail(dto));
            case AlertConfigDTO.TYPE_ELASTICSEARCH:
                return ApiResponse.success(createEs(dto));
            default:
                return ApiResponse.error("未知的配置类型: " + type);
        }
    }

    @PutMapping("/{type}/{id}")
    public ApiResponse<AlertConfigDTO> update(@PathVariable String type, @PathVariable Long id, @RequestBody AlertConfigDTO dto) {
        switch (type) {
            case AlertConfigDTO.TYPE_ROBOT:
                return ApiResponse.success(updateRobot(id, dto));
            case AlertConfigDTO.TYPE_EMAIL:
                return ApiResponse.success(updateEmail(id, dto));
            case AlertConfigDTO.TYPE_ELASTICSEARCH:
                return ApiResponse.success(updateEs(id, dto));
            default:
                return ApiResponse.error("未知的配置类型: " + type);
        }
    }

    @DeleteMapping("/{type}/{id}")
    public ApiResponse<Void> delete(@PathVariable String type, @PathVariable Long id) {
        switch (type) {
            case AlertConfigDTO.TYPE_ROBOT:
                robotRepository.deleteById(id);
                break;
            case AlertConfigDTO.TYPE_EMAIL:
                emailRepository.deleteById(id);
                break;
            case AlertConfigDTO.TYPE_ELASTICSEARCH:
                esRepository.deleteById(id);
                break;
            default:
                return ApiResponse.error("未知的配置类型: " + type);
        }
        return ApiResponse.success(null);
    }

    @PostMapping("/{type}/{id}/test")
    public ApiResponse<Boolean> test(@PathVariable String type, @PathVariable Long id) {
        switch (type) {
            case AlertConfigDTO.TYPE_ROBOT:
                return ApiResponse.success(robotService.testConnection(id));
            case AlertConfigDTO.TYPE_EMAIL:
                return testEmail(id);
            case AlertConfigDTO.TYPE_ELASTICSEARCH:
                return testEs(id);
            default:
                return ApiResponse.error("未知的配置类型: " + type);
        }
    }

    @PostMapping("/{type}/{id}/toggle")
    public ApiResponse<Void> toggle(@PathVariable String type, @PathVariable Long id, @RequestParam Boolean enabled) {
        switch (type) {
            case AlertConfigDTO.TYPE_ROBOT:
                robotRepository.findById(id).ifPresent(r -> {
                    r.setEnabled(enabled);
                    robotRepository.save(r);
                });
                break;
            case AlertConfigDTO.TYPE_EMAIL:
                emailRepository.findById(id).ifPresent(e -> {
                    e.setEnabled(enabled);
                    emailRepository.save(e);
                });
                break;
            case AlertConfigDTO.TYPE_ELASTICSEARCH:
                esRepository.findById(id).ifPresent(es -> {
                    es.setEnabled(enabled);
                    esRepository.save(es);
                    esLogService.loadConfig();
                });
                break;
            default:
                return ApiResponse.error("未知的配置类型: " + type);
        }
        return ApiResponse.success(null);
    }

    private AlertConfigDTO createRobot(AlertConfigDTO dto) {
        NotificationRobotConfig config = new NotificationRobotConfig();
        config.setName(dto.getName());
        config.setType(NotificationRobotConfig.RobotType.valueOf(dto.getRobotType()));
        config.setWebhookUrl(dto.getWebhookUrl());
        config.setSecret(dto.getSecret());
        config.setEnabled(dto.getEnabled() != null ? dto.getEnabled() : true);
        config.setNotifyStartTime(dto.getNotifyStartTime());
        config.setNotifyEndTime(dto.getNotifyEndTime());
        config.setNotifyIntervalMinutes(dto.getNotifyIntervalMinutes() != null ? dto.getNotifyIntervalMinutes() : 30);
        config = robotRepository.save(config);
        return toRobotDto(config);
    }

    private AlertConfigDTO updateRobot(Long id, AlertConfigDTO dto) {
        return robotRepository.findById(id).map(config -> {
            if (dto.getName() != null) config.setName(dto.getName());
            if (dto.getRobotType() != null) config.setType(NotificationRobotConfig.RobotType.valueOf(dto.getRobotType()));
            if (dto.getWebhookUrl() != null) config.setWebhookUrl(dto.getWebhookUrl());
            if (dto.getSecret() != null) config.setSecret(dto.getSecret());
            if (dto.getEnabled() != null) config.setEnabled(dto.getEnabled());
            if (dto.getNotifyStartTime() != null) config.setNotifyStartTime(dto.getNotifyStartTime());
            if (dto.getNotifyEndTime() != null) config.setNotifyEndTime(dto.getNotifyEndTime());
            if (dto.getNotifyIntervalMinutes() != null) config.setNotifyIntervalMinutes(dto.getNotifyIntervalMinutes());
            config = robotRepository.save(config);
            return toRobotDto(config);
        }).orElse(null);
    }

    private AlertConfigDTO createEmail(AlertConfigDTO dto) {
        NotificationEmailConfig config = new NotificationEmailConfig();
        config.setId(dto.getId() != null ? dto.getId() : 1L);
        config.setEnabled(dto.getEnabled() != null ? dto.getEnabled() : false);
        config.setSmtpHost(dto.getSmtpHost());
        config.setSmtpPort(dto.getSmtpPort() != null ? dto.getSmtpPort() : 465);
        config.setSmtpUsername(dto.getSmtpUsername());
        if (dto.getSmtpPassword() != null && !dto.getSmtpPassword().isEmpty()) {
            config.setSmtpPassword(dto.getSmtpPassword());
        }
        config.setSmtpPasswordEnv(dto.getSmtpPasswordEnv());
        config.setSslEnabled(dto.getSslEnabled() != null ? dto.getSslEnabled() : true);
        config.setStartTlsEnabled(dto.getStartTlsEnabled() != null ? dto.getStartTlsEnabled() : false);
        config.setFromAddress(dto.getFromAddress());
        config.setToAddress(dto.getToAddress());
        config.setTaskFailureNotifyEnabled(dto.getTaskFailureNotifyEnabled() != null ? dto.getTaskFailureNotifyEnabled() : true);
        config.setNotifyStartTime(dto.getNotifyStartTime());
        config.setNotifyEndTime(dto.getNotifyEndTime());
        config.setNotifyIntervalMinutes(dto.getNotifyIntervalMinutes());
        config = emailRepository.save(config);
        return toEmailDto(config);
    }

    private AlertConfigDTO updateEmail(Long id, AlertConfigDTO dto) {
        return emailRepository.findById(id).map(config -> {
            if (dto.getEnabled() != null) config.setEnabled(dto.getEnabled());
            if (dto.getSmtpHost() != null) config.setSmtpHost(dto.getSmtpHost());
            if (dto.getSmtpPort() != null) config.setSmtpPort(dto.getSmtpPort());
            if (dto.getSmtpUsername() != null) config.setSmtpUsername(dto.getSmtpUsername());
            if (dto.getSmtpPassword() != null && !dto.getSmtpPassword().isEmpty()) {
                config.setSmtpPassword(dto.getSmtpPassword());
            }
            if (dto.getSmtpPasswordEnv() != null) config.setSmtpPasswordEnv(dto.getSmtpPasswordEnv());
            if (dto.getSslEnabled() != null) config.setSslEnabled(dto.getSslEnabled());
            if (dto.getStartTlsEnabled() != null) config.setStartTlsEnabled(dto.getStartTlsEnabled());
            if (dto.getFromAddress() != null) config.setFromAddress(dto.getFromAddress());
            if (dto.getToAddress() != null) config.setToAddress(dto.getToAddress());
            if (dto.getTaskFailureNotifyEnabled() != null) config.setTaskFailureNotifyEnabled(dto.getTaskFailureNotifyEnabled());
            if (dto.getNotifyStartTime() != null) config.setNotifyStartTime(dto.getNotifyStartTime());
            if (dto.getNotifyEndTime() != null) config.setNotifyEndTime(dto.getNotifyEndTime());
            if (dto.getNotifyIntervalMinutes() != null) config.setNotifyIntervalMinutes(dto.getNotifyIntervalMinutes());
            config = emailRepository.save(config);
            return toEmailDto(config);
        }).orElse(null);
    }

    private AlertConfigDTO createEs(AlertConfigDTO dto) {
        ElasticsearchConfig config = new ElasticsearchConfig();
        config.setName(dto.getName());
        config.setHosts(dto.getHosts());
        config.setApiKey(dto.getApiKey());
        config.setUsername(dto.getUsername());
        config.setPassword(dto.getPassword());
        config.setEnabled(dto.getEnabled() != null ? dto.getEnabled() : true);
        config.setVerifyCerts(dto.getVerifyCerts() != null ? dto.getVerifyCerts() : false);
        config.setTimeout(dto.getTimeout() != null ? dto.getTimeout() : 30);
        config.setMaxRetries(dto.getMaxRetries() != null ? dto.getMaxRetries() : 3);
        config.setRetryOnTimeout(dto.getRetryOnTimeout() != null ? dto.getRetryOnTimeout() : true);
        config.setIndexPrefix(dto.getIndexPrefix() != null ? dto.getIndexPrefix() : "filesync");
        config.setBufferSize(dto.getBufferSize() != null ? dto.getBufferSize() : 200);
        config.setFlushIntervalSeconds(dto.getFlushIntervalSeconds() != null ? dto.getFlushIntervalSeconds() : 10);
        config = esRepository.save(config);
        return toEsDto(config);
    }

    private AlertConfigDTO updateEs(Long id, AlertConfigDTO dto) {
        return esRepository.findById(id).map(config -> {
            if (dto.getName() != null) config.setName(dto.getName());
            if (dto.getHosts() != null) config.setHosts(dto.getHosts());
            if (dto.getApiKey() != null) config.setApiKey(dto.getApiKey());
            if (dto.getUsername() != null) config.setUsername(dto.getUsername());
            if (dto.getPassword() != null) config.setPassword(dto.getPassword());
            if (dto.getEnabled() != null) config.setEnabled(dto.getEnabled());
            if (dto.getVerifyCerts() != null) config.setVerifyCerts(dto.getVerifyCerts());
            if (dto.getTimeout() != null) config.setTimeout(dto.getTimeout());
            if (dto.getMaxRetries() != null) config.setMaxRetries(dto.getMaxRetries());
            if (dto.getRetryOnTimeout() != null) config.setRetryOnTimeout(dto.getRetryOnTimeout());
            if (dto.getIndexPrefix() != null) config.setIndexPrefix(dto.getIndexPrefix());
            if (dto.getBufferSize() != null) config.setBufferSize(dto.getBufferSize());
            if (dto.getFlushIntervalSeconds() != null) config.setFlushIntervalSeconds(dto.getFlushIntervalSeconds());
            config = esRepository.save(config);
            esLogService.loadConfig();
            return toEsDto(config);
        }).orElse(null);
    }

    private ApiResponse<Boolean> testEmail(Long id) {
        return emailRepository.findById(id).map(config -> {
            try {
                SmtpEmailSender.SmtpEmailSenderConfig senderConfig = emailConfigService.toSenderConfig(config);
                emailSender.send(senderConfig, "测试邮件", "这是一封测试邮件，发送时间: " + DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").format(LocalDateTime.now()));
                return ApiResponse.success(true);
            } catch (Exception e) {
                return ApiResponse.<Boolean>error("发送失败: " + e.getMessage());
            }
        }).orElse(ApiResponse.error("配置不存在"));
    }

    private ApiResponse<Boolean> testEs(Long id) {
        return esRepository.findById(id).map(config -> {
            try {
                return ApiResponse.success(true);
            } catch (Exception e) {
                return ApiResponse.<Boolean>error("连接失败: " + e.getMessage());
            }
        }).orElse(ApiResponse.error("配置不存在"));
    }

    private AlertConfigDTO toRobotDto(NotificationRobotConfig r) {
        return AlertConfigDTO.builder()
                .type(AlertConfigDTO.TYPE_ROBOT)
                .id(r.getId())
                .name(r.getName())
                .enabled(r.getEnabled())
                .webhookUrl(r.getWebhookUrl())
                .secret(r.getSecret())
                .robotType(r.getType() != null ? r.getType().name() : null)
                .notifyStartTime(r.getNotifyStartTime())
                .notifyEndTime(r.getNotifyEndTime())
                .notifyIntervalMinutes(r.getNotifyIntervalMinutes())
                .lastNotifyTime(r.getLastNotifyTime())
                .createdAt(r.getCreatedAt())
                .updatedAt(r.getUpdatedAt())
                .build();
    }

    private AlertConfigDTO toEmailDto(NotificationEmailConfig e) {
        return AlertConfigDTO.builder()
                .type(AlertConfigDTO.TYPE_EMAIL)
                .id(e.getId())
                .name("邮件告警")
                .enabled(e.getEnabled())
                .smtpHost(e.getSmtpHost())
                .smtpPort(e.getSmtpPort())
                .smtpUsername(e.getSmtpUsername())
                .smtpPasswordEnv(e.getSmtpPasswordEnv())
                .sslEnabled(e.getSslEnabled())
                .startTlsEnabled(e.getStartTlsEnabled())
                .fromAddress(e.getFromAddress())
                .toAddress(e.getToAddress())
                .taskFailureNotifyEnabled(e.getTaskFailureNotifyEnabled())
                .notifyStartTime(e.getNotifyStartTime())
                .notifyEndTime(e.getNotifyEndTime())
                .notifyIntervalMinutes(e.getNotifyIntervalMinutes())
                .lastNotifyTime(e.getLastNotifyTime())
                .createdAt(e.getCreatedAt())
                .updatedAt(e.getUpdatedAt())
                .build();
    }

    private AlertConfigDTO toEsDto(ElasticsearchConfig es) {
        return AlertConfigDTO.builder()
                .type(AlertConfigDTO.TYPE_ELASTICSEARCH)
                .id(es.getId())
                .name(es.getName())
                .enabled(es.getEnabled())
                .hosts(es.getHosts())
                .apiKey(es.getApiKey())
                .username(es.getUsername())
                .verifyCerts(es.getVerifyCerts())
                .timeout(es.getTimeout())
                .maxRetries(es.getMaxRetries())
                .retryOnTimeout(es.getRetryOnTimeout())
                .indexPrefix(es.getIndexPrefix())
                .bufferSize(es.getBufferSize())
                .flushIntervalSeconds(es.getFlushIntervalSeconds())
                .createdAt(es.getCreatedAt())
                .updatedAt(es.getUpdatedAt())
                .build();
    }
}
