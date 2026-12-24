package com.synccloud.filesync.service;

import com.synccloud.filesync.entity.CrawlerAdapter;
import com.synccloud.filesync.entity.CrawlerSiteTypeConfig;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.CrawlerAdapterRepository;
import com.synccloud.filesync.repository.CrawlerSiteTypeConfigRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class CrawlerSiteTypeConfigService {
    private final CrawlerSiteTypeConfigRepository repository;
    private final CrawlerAdapterRepository adapterRepository;

    public List<Map<String, Object>> list() {
        List<Map<String, Object>> result = new ArrayList<>();
        for (CrawlerAdapter adapter : adapterRepository.findAll()) {
            result.add(toView(adapter.getAdapter()));
        }
        return result;
    }

    public Map<String, Object> get(String adapter) {
        return toView(adapter);
    }

    @Transactional
    public Map<String, Object> update(String adapter, CrawlerSiteTypeConfig input) {
        CrawlerSiteTypeConfig config = repository.findById(adapter)
                .orElseGet(() -> CrawlerSiteTypeConfig.builder().adapter(adapter).build());
        if (input.getFailureThreshold() != null) {
            if (input.getFailureThreshold() < 1 || input.getFailureThreshold() > 10) {
                throw new BusinessException("失败阈值必须在 1-10 之间");
            }
            config.setFailureThreshold(input.getFailureThreshold());
        }
        if (input.getCooldownMinutes() != null) {
            if (input.getCooldownMinutes() < 1 || input.getCooldownMinutes() > 1440) {
                throw new BusinessException("冷却时长必须在 1-1440 分钟之间");
            }
            config.setCooldownMinutes(input.getCooldownMinutes());
        }
        if (input.getQuotaCooldownMinutes() != null) {
            if (input.getQuotaCooldownMinutes() < 1 || input.getQuotaCooldownMinutes() > 1440) {
                throw new BusinessException("配额冷却时长必须在 1-1440 分钟之间");
            }
            config.setQuotaCooldownMinutes(input.getQuotaCooldownMinutes());
        }
        config.setUpdatedAt(LocalDateTime.now());
        repository.save(config);
        return toView(adapter);
    }

    public CrawlerSiteTypeConfig resolve(String adapter) {
        return repository.findById(adapter)
                .orElseGet(() -> CrawlerSiteTypeConfig.builder()
                        .adapter(adapter)
                        .failureThreshold(3)
                        .cooldownMinutes(10)
                        .quotaCooldownMinutes(30)
                        .build());
    }

    private Map<String, Object> toView(String adapter) {
        CrawlerSiteTypeConfig config = resolve(adapter);
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("adapter", adapter);
        view.put("failureThreshold", config.getFailureThreshold());
        view.put("cooldownMinutes", config.getCooldownMinutes());
        view.put("quotaCooldownMinutes", config.getQuotaCooldownMinutes());
        view.put("updatedAt", config.getUpdatedAt());
        return view;
    }
}
