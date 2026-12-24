package com.synccloud.filesync.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.dto.CrawlerAdapterReportRequest;
import com.synccloud.filesync.entity.CrawlerAdapter;
import com.synccloud.filesync.repository.CrawlerAdapterRepository;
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
public class CrawlerAdapterRegistryService {
    private final CrawlerAdapterRepository repository;
    private final ObjectMapper crawlerObjectMapper;

    public List<Map<String, Object>> list() {
        List<Map<String, Object>> result = new ArrayList<>();
        for (CrawlerAdapter adapter : repository.findAll()) {
            result.add(toView(adapter));
        }
        return result;
    }

    @Transactional
    public List<Map<String, Object>> report(CrawlerAdapterReportRequest request) {
        if (request == null || request.getAdapters() == null) {
            return list();
        }
        for (CrawlerAdapterReportRequest.AdapterItem item : request.getAdapters()) {
            if (item.getAdapter() == null || item.getAdapter().isBlank()) {
                continue;
            }
            String key = item.getAdapter().trim().toLowerCase();
            CrawlerAdapter adapter = repository.findById(key)
                    .orElseGet(() -> CrawlerAdapter.builder().adapter(key).build());
            if (item.getDisplayName() != null && !item.getDisplayName().isBlank()) {
                adapter.setDisplayName(item.getDisplayName().trim());
            } else if (adapter.getDisplayName() == null) {
                adapter.setDisplayName(key);
            }
            adapter.setCapabilitiesJson(writeJson(item.getCapabilities()));
            adapter.setWorkerInstance(request.getWorkerInstance());
            adapter.setReportedAt(LocalDateTime.now());
            repository.save(adapter);
        }
        return list();
    }

    private Map<String, Object> toView(CrawlerAdapter adapter) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("adapter", adapter.getAdapter());
        view.put("displayName", adapter.getDisplayName());
        view.put("capabilities", readJson(adapter.getCapabilitiesJson()));
        view.put("taskFormSchema", readJson(adapter.getTaskFormSchemaJson()));
        view.put("optionsSchema", readJson(adapter.getOptionsSchemaJson()));
        view.put("workerInstance", adapter.getWorkerInstance());
        view.put("reportedAt", adapter.getReportedAt());
        boolean stale = adapter.getReportedAt() == null
                || adapter.getReportedAt().isBefore(LocalDateTime.now().minusMinutes(10));
        view.put("stale", stale);
        return view;
    }

    private String writeJson(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return crawlerObjectMapper.writeValueAsString(value);
        } catch (Exception e) {
            return null;
        }
    }

    private Object readJson(String value) {
        if (value == null || value.isBlank()) {
            return Map.of();
        }
        try {
            return crawlerObjectMapper.readValue(value, Object.class);
        } catch (Exception e) {
            return Map.of();
        }
    }
}
