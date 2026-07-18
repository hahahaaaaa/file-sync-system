package com.synccloud.filesync.controller;

import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.dto.NotificationEmailConfigDTO;
import com.synccloud.filesync.entity.NotificationEmailConfig;
import com.synccloud.filesync.service.NotificationEmailConfigService;
import com.synccloud.filesync.service.SmtpEmailSender;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

@RestController
@RequestMapping("/notification/email-config")
@RequiredArgsConstructor
public class NotificationEmailConfigController {
    private final NotificationEmailConfigService configService;
    private final SmtpEmailSender emailSender;

    @GetMapping
    public ApiResponse<NotificationEmailConfigDTO> getConfig() {
        return ApiResponse.success(configService.getSafeDto());
    }

    @PutMapping
    public ApiResponse<NotificationEmailConfigDTO> saveConfig(@RequestBody NotificationEmailConfigDTO dto) {
        return ApiResponse.success("保存成功", configService.save(dto));
    }

    @PostMapping("/test")
    public ApiResponse<Void> sendTest(@RequestBody(required = false) TestEmailRequest req) {
        NotificationEmailConfig cfg = configService.getOrCreate();
        SmtpEmailSender.SmtpEmailSenderConfig senderConfig = configService.toSenderConfig(cfg);
        String toAddress = req != null && req.toAddress() != null && !req.toAddress().isBlank()
                ? req.toAddress().trim()
                : senderConfig.toAddress();

        SmtpEmailSender.SmtpEmailSenderConfig testConfig = new SmtpEmailSender.SmtpEmailSenderConfig(
                true,
                senderConfig.smtpHost(),
                senderConfig.smtpPort(),
                senderConfig.username(),
                senderConfig.password(),
                senderConfig.sslEnabled(),
                senderConfig.startTlsEnabled(),
                senderConfig.fromAddress(),
                toAddress
        );

        String subject = (req != null && req.subject() != null && !req.subject().isBlank())
                ? req.subject().trim()
                : "文件同步系统测试邮件";
        String content = (req != null && req.content() != null && !req.content().isBlank())
                ? req.content()
                : "这是一封测试邮件，用于验证 SMTP 配置是否可用。\n\n发送时间: " + DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").format(LocalDateTime.now());

        emailSender.send(testConfig, subject, content);
        return ApiResponse.success("发送成功", null);
    }

    public record TestEmailRequest(String toAddress, String subject, String content) {
    }
}

