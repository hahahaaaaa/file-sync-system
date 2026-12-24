package com.synccloud.filesync.service;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicInteger;

@Service
public class PageAccessService {
    public static final Duration REMEMBER_TTL = Duration.ofDays(30);
    private static final Duration TAB_TTL = Duration.ofDays(1);
    private final SecureRandom random = new SecureRandom();
    private final Cache<String, AtomicInteger> attempts = Caffeine.newBuilder()
            .maximumSize(10000).expireAfterWrite(Duration.ofMinutes(1)).build();
    private final StringRedisTemplate redis;
    private final boolean enabled;
    private final byte[] password;

    public PageAccessService(StringRedisTemplate redis,
                             @Value("${page-access.enabled:false}") boolean enabled,
                             @Value("${page-access.password:}") String password) {
        this.redis = redis;
        this.enabled = enabled;
        this.password = password.isBlank() ? new byte[0] : password.getBytes(StandardCharsets.UTF_8);
    }

    public enum State { DISABLED, UNCONFIGURED, LOCKED, OPEN, INVALID, THROTTLED }

    public State status(String device, String tab) {
        if (!enabled) return State.DISABLED;
        if (password.length == 0) return State.UNCONFIGURED;
        return valid(device, true) || valid(tab, false) ? State.OPEN : State.LOCKED;
    }

    private boolean valid(String token, boolean remember) {
        return token != null && token.matches("[A-Za-z0-9_-]{43}")
                && Boolean.TRUE.equals(redis.hasKey(key(token, remember)));
    }

    // Redis 仅保存不可逆的索引。更改密码后旧凭证无法再命中。
    private String key(String token, boolean remember) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(token.getBytes(StandardCharsets.US_ASCII));
            digest.update(password);
            return "filesync:page:" + (remember ? "device:" : "tab:")
                    + java.util.HexFormat.of().formatHex(digest.digest());
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public record Result(State state, String token) {}

    public Result verify(String input, boolean remember, String address) {
        State state = status(null, null);
        if (state != State.LOCKED) return new Result(state, null);
        if (attempts.get(address, ignored -> new AtomicInteger()).incrementAndGet() > 10) {
            return new Result(State.THROTTLED, null);
        }
        if (input == null || !MessageDigest.isEqual(password, input.getBytes(StandardCharsets.UTF_8))) {
            return new Result(State.INVALID, null);
        }
        attempts.invalidate(address);
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        redis.opsForValue().set(key(token, remember), "1", remember ? REMEMBER_TTL : TAB_TTL);
        return new Result(State.OPEN, token);
    }
}
