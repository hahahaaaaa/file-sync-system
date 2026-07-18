package com.synccloud.filesync.service.emby;

import com.synccloud.filesync.service.EmbyClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Locale;

/**
 * Emby 刷新调度服务
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EmbyRefreshService {

    private final EmbyClient embyClient;

    public void refresh(String serverUrl, String apiKey, String mode, List<String> libraryIds) throws Exception {
        String m = mode == null ? "" : mode.trim().toUpperCase(Locale.ROOT);
        if ("LIBRARIES".equals(m)) {
            if (libraryIds == null || libraryIds.isEmpty()) {
                throw new IllegalArgumentException("未选择媒体库");
            }
            log.info("触发Emby指定媒体库刷新: serverUrl={}, libraryIds={}", serverUrl, libraryIds);
            for (String id : libraryIds) {
                if (id == null || id.isBlank()) continue;
                embyClient.refreshItem(serverUrl, apiKey, id, true);
            }
            return;
        }
        log.info("触发Emby全量媒体库刷新: serverUrl={}", serverUrl);
        embyClient.refreshLibrary(serverUrl, apiKey);
    }
}
