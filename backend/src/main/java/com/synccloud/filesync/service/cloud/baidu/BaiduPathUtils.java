package com.synccloud.filesync.service.cloud.baidu;

import com.synccloud.filesync.config.BaiduPanProperties;
import org.springframework.stereotype.Component;

/**
 * 百度网盘路径工具
 */
@Component
public class BaiduPathUtils {

    private final BaiduPanProperties baiduPanProperties;

    public BaiduPathUtils(BaiduPanProperties baiduPanProperties) {
        this.baiduPanProperties = baiduPanProperties;
    }

    public String normalizeBaiduPath(String path) {
        if (path == null || path.isBlank()) return "/";
        String p = path.trim();
        if (!p.startsWith("/")) p = "/" + p;
        if (p.length() > 1 && p.endsWith("/")) p = p.substring(0, p.length() - 1);
        return p;
    }

    public String joinBaiduPath(String base, String relative) {
        String b = normalizeBaiduPath(base);
        String r = relative != null ? relative.replace('\\', '/') : "";
        while (r.startsWith("/")) r = r.substring(1);
        if (r.isBlank()) return b;
        return (b.endsWith("/") ? b : b + "/") + r;
    }

    public String applyBaiduAppsPrefix(String basePath) {
        String appName = baiduPanProperties != null ? baiduPanProperties.getAppName() : null;
        if (appName == null || appName.isBlank()) return basePath;
        String app = appName.trim();
        String b = normalizeBaiduPath(basePath);
        String prefix = "/apps/" + app;
        if ("/".equals(b)) return prefix;
        if (b.startsWith("/apps/")) return b;
        return prefix + b;
    }
}
