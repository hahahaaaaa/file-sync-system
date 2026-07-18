package com.synccloud.filesync.service.oauth;

import com.synccloud.filesync.repository.OAuthTokenRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * OAuth 账号 ID 生成与处理工具
 */
@Component
@RequiredArgsConstructor
public class OAuthAccountIdHelper {

    private final OAuthTokenRepository tokenRepository;

    public String sanitizeAccountId(String input) {
        if (input == null) return "";
        String s = input.trim();
        if (s.isEmpty()) return "";
        s = s.replaceAll("[^a-zA-Z0-9._-]+", "_");
        s = s.replaceAll("_+", "_");
        s = s.replaceAll("^[_\\-\\.]+|[_\\-\\.]+$", "");
        return s;
    }

    public String ensureUniqueAccountId(String base) {
        String b = base != null ? base.trim() : "";
        if (b.isBlank()) {
            b = "cloud115_" + System.currentTimeMillis();
        }
        String candidate = b;
        int n = 2;
        while (tokenRepository.findByAccountId(candidate).isPresent()) {
            candidate = b + "_" + n;
            n++;
        }
        return candidate;
    }
}
