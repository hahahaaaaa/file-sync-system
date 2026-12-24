package com.synccloud.filesync.controller;

import com.synccloud.filesync.config.BaiduPanProperties;
import com.synccloud.filesync.config.Cloud115Properties;
import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.dto.OAuthAccountUpdateDTO;
import com.synccloud.filesync.entity.OAuthToken;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.service.OAuthService;
import com.synccloud.filesync.storage.StorageProvider;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 认证控制器
 */
@Slf4j
@RestController
@RequestMapping("/auth")
@RequiredArgsConstructor
public class AuthController {
    
    private final OAuthService oAuthService;
    private final Cloud115Properties cloud115Properties;
    private final BaiduPanProperties baiduPanProperties;
    
    /**
     * 获取授权URL
     */
    @GetMapping("/url")
    public ApiResponse<Map<String, String>> getAuthUrl(
            @RequestParam(defaultValue = "CLOUD115") String provider,
            @RequestParam(defaultValue = "filesync") String state,
            @RequestParam(required = false) String clientId,
            @RequestParam(required = false) String redirectUri) {
        StorageProvider p = parseProvider(provider);
        String url = oAuthService.getAuthorizationUrl(p, state, clientId, redirectUri);
        Map<String, String> result = new HashMap<>();
        result.put("authUrl", url);
        return ApiResponse.success(result);
    }
    
    /**
     * 获取默认配置
     */
    @GetMapping("/config")
    public ApiResponse<Map<String, String>> getDefaultConfig(@RequestParam(defaultValue = "CLOUD115") String provider) {
        StorageProvider p = parseProvider(provider);
        Map<String, String> config = new HashMap<>();
        config.put("provider", p.name());
        if (p == StorageProvider.BAIDU_PAN) {
            config.put("clientId", baiduPanProperties.getClientId());
            config.put("clientSecret", baiduPanProperties.getClientSecret());
            config.put("redirectUri", baiduPanProperties.getRedirectUri());
            config.put("scope", baiduPanProperties.getScope());
            config.put("deviceId", baiduPanProperties.getDeviceId());
        } else {
            config.put("clientId", cloud115Properties.getClientId());
            config.put("clientSecret", cloud115Properties.getClientSecret());
            config.put("redirectUri", cloud115Properties.getRedirectUri());
        }
        return ApiResponse.success(config);
    }
    
    /**
     * 使用授权码获取令牌
     */
    @PostMapping("/token")
    public ApiResponse<OAuthToken> exchangeToken(
            @RequestParam(defaultValue = "CLOUD115") String provider,
            @RequestParam String code,
            @RequestParam(required = false) String accountId,
            @RequestParam(required = false) String accountName,
            @RequestParam(required = false) String clientId,
            @RequestParam(required = false) String clientSecret,
            @RequestParam(required = false) String redirectUri) {
        try {
            StorageProvider p = parseProvider(provider);
            OAuthToken token = oAuthService.exchangeCodeForToken(p, code, accountId, accountName, clientId, clientSecret, redirectUri);
            return ApiResponse.success("授权成功", token);
        } catch (BusinessException e) {
            log.warn("获取令牌失败: {}", e.getMessage());
            return ApiResponse.error(e.getMessage());
        } catch (Exception e) {
            log.error("获取令牌失败", e);
            return ApiResponse.error("获取令牌失败: " + e.getMessage());
        }
    }

    @GetMapping(value = "/baidu/callback", produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> baiduCallback(
            @RequestParam(required = false) String code,
            @RequestParam(required = false) String state,
            @RequestParam(required = false) String error,
            @RequestParam(required = false) String error_description) {
        String safeCode = code == null ? "" : code.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
        String safeState = state == null ? "" : state.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
        String safeError = error == null ? "" : error.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
        String safeErrorDesc = error_description == null ? "" : error_description.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");

        String html = """
                <!doctype html>
                <html lang="zh-CN">
                <head>
                  <meta charset="utf-8" />
                  <meta name="viewport" content="width=device-width, initial-scale=1" />
                  <title>百度网盘授权回调</title>
                  <style>
                    body{font-family: -apple-system,BlinkMacSystemFont,Segoe UI,Roboto,Helvetica,Arial; margin: 24px; color:#303133;}
                    .box{max-width: 860px; margin: 0 auto;}
                    .card{border:1px solid #ebeef5; border-radius: 8px; padding: 16px; background:#fff;}
                    .row{margin: 10px 0;}
                    .label{font-weight: 600; margin-bottom: 6px;}
                    .mono{font-family: ui-monospace,SFMono-Regular,Menlo,Monaco,Consolas,monospace; padding:10px 12px; background:#f5f7fa; border-radius:6px; word-break: break-all;}
                    button{padding: 8px 12px; border:1px solid #dcdfe6; background:#fff; border-radius:6px; cursor:pointer;}
                    button.primary{background:#409eff; color:#fff; border-color:#409eff;}
                    .hint{color:#606266; font-size: 13px; line-height: 1.6;}
                    .err{color:#f56c6c;}
                  </style>
                </head>
                <body>
                  <div class="box">
                    <h2>百度网盘授权回调</h2>
                    <div class="card">
                      <div class="row">
                        <div class="label">code</div>
                        <div id="code" class="mono">%s</div>
                      </div>
                      <div class="row">
                        <div class="label">state</div>
                        <div class="mono">%s</div>
                      </div>
                      <div class="row">
                        <div class="label err">error</div>
                        <div class="mono err">%s</div>
                      </div>
                      <div class="row">
                        <div class="label err">error_description</div>
                        <div class="mono err">%s</div>
                      </div>
                      <div class="row" style="display:flex; gap:10px; flex-wrap:wrap;">
                        <button class="primary" onclick="copyCode()">复制 code</button>
                        <button onclick="window.close()">关闭页面</button>
                      </div>
                      <div class="row hint">
                        将 code 复制后，回到系统设置页的“百度网盘授权”弹窗中粘贴并提交即可完成授权。
                      </div>
                    </div>
                  </div>
                  <script>
                    function copyCode(){
                      var el = document.getElementById('code');
                      var text = el ? el.textContent : '';
                      if(!text){ alert('未获取到 code'); return; }
                      navigator.clipboard.writeText(text).then(function(){ alert('已复制'); }).catch(function(){
                        try{
                          var ta = document.createElement('textarea');
                          ta.value = text;
                          document.body.appendChild(ta);
                          ta.select();
                          document.execCommand('copy');
                          document.body.removeChild(ta);
                          alert('已复制');
                        }catch(e){
                          alert('复制失败，请手动选择复制');
                        }
                      });
                    }
                  </script>
                </body>
                </html>
                """.formatted(safeCode, safeState, safeError, safeErrorDesc);

        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("text/html; charset=UTF-8"))
                .body(html);
    }
    
    /**
     * 刷新令牌
     */
    @PostMapping("/refresh")
    public ApiResponse<Boolean> refreshToken(@RequestParam(defaultValue = "CLOUD115") String provider) {
        try {
            StorageProvider p = parseProvider(provider);
            OAuthToken token = oAuthService.getActiveToken(p)
                    .orElseThrow(() -> new BusinessException("没有活跃的令牌"));
            boolean success = oAuthService.refreshTokenWithNotify(token, "手动刷新，账号ID=" + token.getAccountId());
            return ApiResponse.success(success);
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("刷新令牌失败", e);
            throw new BusinessException("刷新令牌失败: " + e.getMessage(), e);
        }
    }
    
    /**
     * 获取所有账号
     */
    @GetMapping("/accounts")
    public ApiResponse<List<OAuthToken>> getAccounts(@RequestParam(required = false) String provider) {
        List<OAuthToken> tokens;
        if (provider != null && !provider.isBlank()) {
            tokens = oAuthService.getAllTokens(parseProvider(provider));
        } else {
            tokens = oAuthService.getAllTokens();
        }
        return ApiResponse.success(tokens);
    }
    
    /**
     * 设置活跃账号
     */
    @PostMapping("/accounts/{accountId}/activate")
    public ApiResponse<Void> setActiveAccount(@PathVariable String accountId, @RequestParam(defaultValue = "CLOUD115") String provider) {
        oAuthService.setActiveAccount(parseProvider(provider), accountId);
        return ApiResponse.success("已设置活跃账号", null);
    }
    
    /**
     * 重新激活账号（包含令牌刷新）
     */
    @PostMapping("/accounts/{accountId}/reactivate")
    public ApiResponse<Map<String, Object>> reactivateAccount(@PathVariable String accountId, @RequestParam(defaultValue = "CLOUD115") String provider) {
        try {
            StorageProvider p = parseProvider(provider);
            String normalized = p == StorageProvider.BAIDU_PAN && "default".equalsIgnoreCase(accountId) ? "baidu_default" : accountId;
            Map<String, Object> result = oAuthService.reactivateAccount(normalized);
            boolean success = (Boolean) result.get("success");
            String message = (String) result.get("message");
            
            if (success) {
                return ApiResponse.success(message, result);
            } else {
                // 将 result（含 requiresReauth 标志）放入 data，前端可据此引导重新授权
                return ApiResponse.<Map<String, Object>>builder()
                        .success(false)
                        .message(message)
                        .data(result)
                        .build();
            }
        } catch (Exception e) {
            log.error("重新激活账号失败", e);
            return ApiResponse.<Map<String, Object>>error("重新激活失败: " + e.getMessage());
        }
    }
    
    /**
     * 删除账号
     */
    @DeleteMapping("/accounts/{accountId}")
    public ApiResponse<Void> deleteAccount(@PathVariable String accountId, @RequestParam(defaultValue = "CLOUD115") String provider) {
        StorageProvider p = parseProvider(provider);
        String normalized = p == StorageProvider.BAIDU_PAN && "default".equalsIgnoreCase(accountId) ? "baidu_default" : accountId;
        oAuthService.deleteToken(normalized);
        return ApiResponse.success("已删除账号", null);
    }

    @PutMapping("/accounts/{accountId}")
    public ApiResponse<OAuthToken> updateAccount(@PathVariable String accountId, @RequestParam(defaultValue = "CLOUD115") String provider, @RequestBody OAuthAccountUpdateDTO dto) {
        try {
            StorageProvider p = parseProvider(provider);
            String normalized = p == StorageProvider.BAIDU_PAN && "default".equalsIgnoreCase(accountId) ? "baidu_default" : accountId;
            OAuthToken token = oAuthService.updateAccountName(normalized, dto != null ? dto.getAccountName() : null);
            return ApiResponse.success("更新成功", token);
        } catch (Exception e) {
            log.error("更新账号失败", e);
            return ApiResponse.error("更新失败: " + e.getMessage());
        }
    }
    
    /**
     * 检查认证状态
     */
    @GetMapping("/status")
    public ApiResponse<Map<String, Object>> getAuthStatus(@RequestParam(defaultValue = "CLOUD115") String provider) {
        StorageProvider p = parseProvider(provider);
        Map<String, Object> status = new HashMap<>();
        OAuthToken token = oAuthService.getActiveToken(p).orElse(null);
        
        status.put("authenticated", token != null && !token.isExpired());
        status.put("accountId", token != null ? token.getAccountId() : null);
        status.put("accountName", token != null ? token.getAccountName() : null);
        status.put("expiresAt", token != null ? token.getExpiresAt() : null);
        status.put("provider", p.name());
        status.put("requiresReauth", token != null ? Boolean.TRUE.equals(token.getRequiresReauth()) : false);
        
        return ApiResponse.success(status);
    }

    private StorageProvider parseProvider(String provider) {
        if (provider == null || provider.isBlank()) return StorageProvider.CLOUD115;
        String p = provider.trim().toUpperCase();
        if ("115".equals(p) || "CLOUD115".equals(p)) return StorageProvider.CLOUD115;
        if ("BAIDU".equals(p) || "BAIDUPAN".equals(p) || "BAIDU_PAN".equals(p) || "BAIDU-PAN".equals(p)) return StorageProvider.BAIDU_PAN;
        try {
            return StorageProvider.valueOf(p);
        } catch (Exception e) {
            return StorageProvider.CLOUD115;
        }
    }
    
    /**
     * 网络连接诊断
     */
    @GetMapping("/diagnose")
    public ApiResponse<Map<String, Object>> diagnoseNetwork() {
        Map<String, Object> result = new HashMap<>();
        
        String apiBaseUrl = cloud115Properties.getApiBaseUrl();
        String authBaseUrl = cloud115Properties.getAuthBaseUrl();
        
        result.put("apiBaseUrl", apiBaseUrl);
        result.put("authBaseUrl", authBaseUrl);
        
        HttpClient client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(10))
                .build();
        
        // 测试API基础URL
        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(apiBaseUrl))
                    .timeout(Duration.ofSeconds(10))
                    .GET()
                    .build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            result.put("apiConnectable", true);
            result.put("apiStatusCode", response.statusCode());
        } catch (Exception e) {
            result.put("apiConnectable", false);
            result.put("apiError", e.getClass().getSimpleName() + ": " + e.getMessage());
            log.error("连接API服务器失败", e);
        }
        
        // 测试认证基础URL
        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(authBaseUrl))
                    .timeout(Duration.ofSeconds(10))
                    .GET()
                    .build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            result.put("authConnectable", true);
            result.put("authStatusCode", response.statusCode());
        } catch (Exception e) {
            result.put("authConnectable", false);
            result.put("authError", e.getClass().getSimpleName() + ": " + e.getMessage());
            log.error("连接认证服务器失败", e);
        }
        
        // 检查Token状态
        OAuthToken token = oAuthService.getActiveToken().orElse(null);
        result.put("hasToken", token != null);
        if (token != null) {
            result.put("tokenExpired", token.isExpired());
            result.put("tokenExpiresAt", token.getExpiresAt());
        }
        
        return ApiResponse.success(result);
    }
}
