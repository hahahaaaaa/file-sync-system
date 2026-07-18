package com.synccloud.filesync.service;

import com.synccloud.filesync.entity.NotificationEmailConfig;
import com.synccloud.filesync.entity.SyncTask;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

public class EmailAlertNotificationServiceTest {

    @Test
    void shouldSendEmailWhenTaskFailedAndEnabled() {
        NotificationEmailConfigService configService = mock(NotificationEmailConfigService.class);
        SmtpEmailSender emailSender = mock(SmtpEmailSender.class);
        RobotNotificationService robotNotificationService = mock(RobotNotificationService.class);
        AlertContentBuilder contentBuilder = new AlertContentBuilder();

        NotificationEmailConfig cfg = NotificationEmailConfig.builder()
                .id(1L)
                .enabled(true)
                .taskFailureNotifyEnabled(true)
                .smtpHost("smtp.example.com")
                .smtpPort(465)
                .smtpUsername("u@example.com")
                .smtpPassword("p")
                .sslEnabled(true)
                .startTlsEnabled(false)
                .toAddress("to@example.com")
                .build();

        when(configService.getOrCreate()).thenReturn(cfg);
        when(configService.toSenderConfig(cfg)).thenReturn(new SmtpEmailSender.SmtpEmailSenderConfig(
                true,
                "smtp.example.com",
                465,
                "u@example.com",
                "p",
                true,
                false,
                null,
                "to@example.com"
        ));

        EmailAlertNotificationService service = new EmailAlertNotificationService(configService, emailSender, robotNotificationService, contentBuilder);
        SyncTask task = SyncTask.builder().id(123L).taskName("test").syncDirection(SyncTask.SyncDirection.UPLOAD_ONLY).localPath("/a").cloudPath("/b").build();

        service.notifySyncTaskFailed(task, "boom", LocalDateTime.now().plusHours(1));

        verify(emailSender, times(1)).send(any(), anyString(), anyString());
        verify(robotNotificationService, times(1)).notifyAllEnabled(anyString(), anyString());
    }

    @Test
    void shouldNotSendEmailWhenTaskFailureNotifyDisabled() {
        NotificationEmailConfigService configService = mock(NotificationEmailConfigService.class);
        SmtpEmailSender emailSender = mock(SmtpEmailSender.class);
        RobotNotificationService robotNotificationService = mock(RobotNotificationService.class);
        AlertContentBuilder contentBuilder = new AlertContentBuilder();

        NotificationEmailConfig cfg = NotificationEmailConfig.builder()
                .id(1L)
                .enabled(true)
                .taskFailureNotifyEnabled(false)
                .build();
        when(configService.getOrCreate()).thenReturn(cfg);

        EmailAlertNotificationService service = new EmailAlertNotificationService(configService, emailSender, robotNotificationService, contentBuilder);
        SyncTask task = SyncTask.builder().id(123L).taskName("test").build();

        service.notifySyncTaskFailed(task, "boom", null);

        verify(emailSender, never()).send(any(), anyString(), anyString());
        verify(configService, times(1)).getOrCreate();
        verify(configService, never()).toSenderConfig(any());
    }
}

