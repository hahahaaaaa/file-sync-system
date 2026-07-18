package com.synccloud.filesync.service.cloud.baidu;

import com.synccloud.filesync.client.BaiduPanApiClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 百度网盘目录确保器
 */
@Slf4j
@Component
public class BaiduDirectoryEnsurer {

    private final BaiduPanApiClient baiduPanApiClient;

    public BaiduDirectoryEnsurer(BaiduPanApiClient baiduPanApiClient) {
        this.baiduPanApiClient = baiduPanApiClient;
    }

    public void ensureBaiduDirectories(String remoteFilePath, Set<String> createdDirs, Long baiduAccountDbId) {
        if (remoteFilePath == null) return;
        String path = remoteFilePath;
        int idx = path.lastIndexOf('/');
        if (idx <= 0) return;
        String dir = path.substring(0, idx);
        String[] parts = dir.split("/");
        StringBuilder cur = new StringBuilder();
        for (String p : parts) {
            if (p == null || p.isBlank()) continue;
            cur.append("/").append(p);
            String d = cur.toString();
            if (createdDirs.contains(d)) continue;
            try {
                Map<String, String> form = new LinkedHashMap<>();
                form.put("path", d);
                form.put("isdir", "1");
                form.put("rtype", "0");
                baiduPanApiClient.xpanFilePost("create", null, form, baiduAccountDbId);
            } catch (Exception ignored) {
            }
            createdDirs.add(d);
        }
    }
}
