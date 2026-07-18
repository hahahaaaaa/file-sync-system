package com.synccloud.filesync.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.dto.CrawlerSessionBundleInternalDTO;
import com.synccloud.filesync.dto.CrawlerSessionBundleUploadRequest;
import com.synccloud.filesync.entity.CrawlerProxy;
import com.synccloud.filesync.entity.CrawlerSessionBundle;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.CrawlerProxyRepository;
import com.synccloud.filesync.repository.CrawlerSessionBundleRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class CrawlerSettingsService {
    private final CrawlerProxyRepository proxyRepository;
    private final CrawlerSessionBundleRepository sessionBundleRepository;
    private final ObjectMapper crawlerObjectMapper;
    private final CrawlerSecretService secretService;

    public List<CrawlerProxy> listProxies() {
        return proxyRepository.findAll();
    }

    public CrawlerProxy saveProxy(CrawlerProxy proxy) {
        if (proxy.getName() == null || proxy.getName().isBlank()) {
            throw new BusinessException("代理名称不能为空");
        }
        if (proxy.getHost() == null || proxy.getHost().isBlank()) {
            throw new BusinessException("代理地址不能为空");
        }
        if (proxy.getPort() == null || proxy.getPort() <= 0) {
            throw new BusinessException("代理端口不合法");
        }
        proxy.setEncryptedPassword(secretService.encrypt(proxy.getEncryptedPassword()));
        return proxyRepository.save(proxy);
    }

    @Transactional
    public CrawlerProxy testProxy(Long id) {
        CrawlerProxy proxy = proxyRepository.findById(id).orElseThrow(() -> new BusinessException("代理不存在: " + id));
        proxy.setLastTestAt(LocalDateTime.now());
        proxy.setLastTestResult("pending_worker_test");
        proxy.setLastError(null);
        return proxyRepository.save(proxy);
    }

    public List<CrawlerSessionBundle> listSessionBundles(String siteCode) {
        if (siteCode == null || siteCode.isBlank()) {
            return sessionBundleRepository.findAllByOrderByLastSyncedAtDesc();
        }
        return sessionBundleRepository.findBySiteCodeOrderByLastSyncedAtDesc(siteCode.trim().toLowerCase());
    }

    public CrawlerSessionBundle uploadSessionBundle(CrawlerSessionBundleUploadRequest request, String remoteAddr) {
        if (request.getPayload() == null || request.getPayload().isEmpty()) {
            throw new BusinessException("payload不能为空");
        }
        try {
            String payloadJson = crawlerObjectMapper.writeValueAsString(request.getPayload());
            String domainScope = crawlerObjectMapper.writeValueAsString(request.getDomainScope() == null ? List.of() : request.getDomainScope());
            return sessionBundleRepository.save(CrawlerSessionBundle.builder()
                    .siteCode(request.getSiteCode().trim().toLowerCase())
                    .profileId(request.getProfileId().trim())
                    .domainScope(domainScope)
                    .encryptedPayload(secretService.encrypt(payloadJson))
                    .userAgent(request.getUserAgent())
                    .acceptLanguage(request.getAcceptLanguage())
                    .timezone(request.getTimezone())
                    .clientIpHash(hash(remoteAddr))
                    .expiresAt(request.getExpiresAt())
                    .lastSyncedAt(LocalDateTime.now())
                    .status(CrawlerSessionBundle.Status.ACTIVE)
                    .build());
        } catch (Exception e) {
            throw new BusinessException("会话包保存失败: " + e.getMessage(), e);
        }
    }

    public CrawlerSessionBundleInternalDTO getActiveSessionBundleForWorker(String siteCode, String profileId) {
        String normalizedSite = siteCode == null ? "" : siteCode.trim().toLowerCase();
        CrawlerSessionBundle bundle = (profileId == null || profileId.isBlank()
                ? sessionBundleRepository.findFirstBySiteCodeAndStatusOrderByLastSyncedAtDesc(normalizedSite, CrawlerSessionBundle.Status.ACTIVE)
                : sessionBundleRepository.findFirstBySiteCodeAndProfileIdAndStatusOrderByLastSyncedAtDesc(normalizedSite, profileId.trim(), CrawlerSessionBundle.Status.ACTIVE))
                .orElseThrow(() -> new BusinessException("未找到可用会话包: " + normalizedSite));
        if (bundle.getExpiresAt() != null && bundle.getExpiresAt().isBefore(LocalDateTime.now())) {
            bundle.setStatus(CrawlerSessionBundle.Status.EXPIRED);
            sessionBundleRepository.save(bundle);
            throw new BusinessException("会话包已过期: " + bundle.getId());
        }
        try {
            List<String> domains = crawlerObjectMapper.readValue(bundle.getDomainScope(), crawlerObjectMapper.getTypeFactory().constructCollectionType(List.class, String.class));
            Map<String, Object> payload = crawlerObjectMapper.readValue(secretService.decrypt(bundle.getEncryptedPayload()), crawlerObjectMapper.getTypeFactory().constructMapType(Map.class, String.class, Object.class));
            return CrawlerSessionBundleInternalDTO.builder()
                    .id(bundle.getId())
                    .siteCode(bundle.getSiteCode())
                    .profileId(bundle.getProfileId())
                    .domainScope(domains)
                    .payload(payload)
                    .userAgent(bundle.getUserAgent())
                    .acceptLanguage(bundle.getAcceptLanguage())
                    .timezone(bundle.getTimezone())
                    .expiresAt(bundle.getExpiresAt())
                    .lastSyncedAt(bundle.getLastSyncedAt())
                    .build();
        } catch (Exception e) {
            throw new BusinessException("读取会话包失败: " + e.getMessage(), e);
        }
    }

    @Transactional
    public CrawlerSessionBundle revokeSessionBundle(Long id) {
        CrawlerSessionBundle bundle = sessionBundleRepository.findById(id)
                .orElseThrow(() -> new BusinessException("会话包不存在: " + id));
        bundle.setStatus(CrawlerSessionBundle.Status.REVOKED);
        return sessionBundleRepository.save(bundle);
    }

    @Transactional
    public CrawlerSessionBundle markSessionBundleTest(Long id) {
        CrawlerSessionBundle bundle = sessionBundleRepository.findById(id)
                .orElseThrow(() -> new BusinessException("会话包不存在: " + id));
        bundle.setLastSyncedAt(LocalDateTime.now());
        return sessionBundleRepository.save(bundle);
    }

    private String hash(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            return null;
        }
    }
}
