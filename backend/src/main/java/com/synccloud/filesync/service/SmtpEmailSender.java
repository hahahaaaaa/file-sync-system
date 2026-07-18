package com.synccloud.filesync.service;

import jakarta.mail.internet.MimeMessage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.Properties;

@Slf4j
@Service
public class SmtpEmailSender {

    public void send(SmtpEmailSenderConfig config, String subject, String content) {
        if (config == null || !config.enabled()) return;
        if (isBlank(config.smtpHost()) || isBlank(config.username()) || isBlank(config.toAddress())) {
            throw new IllegalArgumentException("SMTP 配置不完整");
        }

        JavaMailSenderImpl sender = new JavaMailSenderImpl();
        sender.setHost(config.smtpHost());
        sender.setPort(config.smtpPort() == null ? 465 : config.smtpPort());
        sender.setUsername(config.username());
        sender.setPassword(config.password());
        sender.setDefaultEncoding(StandardCharsets.UTF_8.name());

        Properties props = sender.getJavaMailProperties();
        props.put("mail.transport.protocol", "smtp");
        props.put("mail.smtp.auth", "true");
        props.put("mail.smtp.ssl.enable", String.valueOf(config.sslEnabled()));
        props.put("mail.smtp.starttls.enable", String.valueOf(config.startTlsEnabled()));
        props.put("mail.smtp.connectiontimeout", "10000");
        props.put("mail.smtp.timeout", "20000");
        props.put("mail.smtp.writetimeout", "20000");

        String from = isBlank(config.fromAddress()) ? config.username() : config.fromAddress();

        try {
            MimeMessage message = sender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, StandardCharsets.UTF_8.name());
            helper.setFrom(from);
            helper.setTo(config.toAddress());
            helper.setSubject(Objects.toString(subject, ""));
            helper.setText(Objects.toString(content, ""), false);
            sender.send(message);
        } catch (Exception e) {
            log.warn("发送告警邮件失败: host={}, to={}, msg={}", config.smtpHost(), config.toAddress(), e.getMessage());
            throw new RuntimeException("发送邮件失败: " + e.getMessage(), e);
        }
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }

    public record SmtpEmailSenderConfig(
            boolean enabled,
            String smtpHost,
            Integer smtpPort,
            String username,
            String password,
            boolean sslEnabled,
            boolean startTlsEnabled,
            String fromAddress,
            String toAddress
    ) {
    }
}

