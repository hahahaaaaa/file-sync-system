package com.synccloud.filesync.service;

import com.synccloud.filesync.entity.RateLimitPolicy;
import com.synccloud.filesync.entity.RateLimitStrategy;
import com.synccloud.filesync.model.ratelimit.RateLimitClearedEvent;
import com.synccloud.filesync.repository.OAuthTokenRepository;
import com.synccloud.filesync.service.ratelimit.RateLimitNotificationService;
import com.synccloud.filesync.service.ratelimit.RateLimitPendingQueue;
import com.synccloud.filesync.service.ratelimit.RateLimitStateService;
import com.synccloud.filesync.storage.StorageProvider;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import java.lang.reflect.Field;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
public class RateLimitServiceTest {
    @Mock
    private SimpMessagingTemplate messagingTemplate;
    @Mock
    private RateLimitPolicyService policyService;
    @Mock
    private CloudAccountService cloudAccountService;
    @Mock
    private EmailAlertNotificationService emailAlertNotificationService;
    @Mock
    private OAuthTokenRepository oAuthTokenRepository;
    @Mock
    private ApplicationEventPublisher eventPublisher;

    private RateLimitService rateLimitService;
    private RateLimitStateService stateService;
    private RateLimitPendingQueue pendingQueue;

    @BeforeEach
    void setUp() {
        RateLimitNotificationService notificationService = new RateLimitNotificationService(messagingTemplate);
        stateService = new RateLimitStateService(
                policyService,
                cloudAccountService,
                emailAlertNotificationService,
                oAuthTokenRepository,
                notificationService,
                eventPublisher
        );
        pendingQueue = new RateLimitPendingQueue(policyService, stateService, notificationService);
        rateLimitService = new RateLimitService(stateService, pendingQueue, notificationService);

        doAnswer(invocation -> {
            pendingQueue.onRateLimitCleared(invocation.getArgument(0));
            return null;
        }).when(eventPublisher).publishEvent(any(RateLimitClearedEvent.class));
    }

    @Test
    void expiredPendingRequestShouldBeRebuiltAndExecuted() throws Exception {
        RateLimitPolicy policy = RateLimitPolicy.builder()
                .enabled(true)
                .strategy(RateLimitStrategy.QUEUE)
                .waitSeconds(1)
                .emailNotify(false)
                .build();
        when(policyService.getEffectivePolicy(any(), any(), any())).thenReturn(policy);

        rateLimitService.triggerRateLimit(StorageProvider.CLOUD115, "default", null, "test");

        CompletableFuture<String> future = new CompletableFuture<>();
        rateLimitService.addPendingRequest(
                StorageProvider.CLOUD115,
                "default",
                null,
                "r1",
                "测试请求",
                () -> "OK",
                future
        );

        Object pendingRequest = getSinglePendingRequest(stateService);
        Field timestampField = pendingRequest.getClass().getDeclaredField("timestamp");
        timestampField.setAccessible(true);
        timestampField.setLong(pendingRequest, System.currentTimeMillis() - TimeUnit.MINUTES.toMillis(31));

        rateLimitService.clearRateLimit(StorageProvider.CLOUD115, "default", null);

        Assertions.assertEquals("OK", future.get(5, TimeUnit.SECONDS));
    }

    @Test
    void tooOldPendingRequestShouldFail() throws Exception {
        RateLimitPolicy policy = RateLimitPolicy.builder()
                .enabled(true)
                .strategy(RateLimitStrategy.QUEUE)
                .waitSeconds(1)
                .emailNotify(false)
                .build();
        when(policyService.getEffectivePolicy(any(), any(), any())).thenReturn(policy);

        rateLimitService.triggerRateLimit(StorageProvider.CLOUD115, "default", null, "test");

        CompletableFuture<String> future = new CompletableFuture<>();
        rateLimitService.addPendingRequest(
                StorageProvider.CLOUD115,
                "default",
                null,
                "r1",
                "测试请求",
                () -> "OK",
                future
        );

        Object pendingRequest = getSinglePendingRequest(stateService);
        Field timestampField = pendingRequest.getClass().getDeclaredField("timestamp");
        timestampField.setAccessible(true);
        timestampField.setLong(pendingRequest, System.currentTimeMillis() - TimeUnit.HOURS.toMillis(25));

        rateLimitService.clearRateLimit(StorageProvider.CLOUD115, "default", null);

        try {
            future.get(2, TimeUnit.SECONDS);
            Assertions.fail("expected exception");
        } catch (ExecutionException e) {
            Assertions.assertTrue(e.getCause().getMessage().contains("请求已过期"));
        }
    }

    private static Object getSinglePendingRequest(RateLimitStateService service) throws Exception {
        Field contextsField = RateLimitStateService.class.getDeclaredField("contexts");
        contextsField.setAccessible(true);
        Map<?, ?> contexts = (Map<?, ?>) contextsField.get(service);
        Object ctx = contexts.values().iterator().next();

        Field pendingRequestsField = ctx.getClass().getDeclaredField("pendingRequests");
        pendingRequestsField.setAccessible(true);
        Queue<?> queue = (Queue<?>) pendingRequestsField.get(ctx);

        return queue.peek();
    }
}

