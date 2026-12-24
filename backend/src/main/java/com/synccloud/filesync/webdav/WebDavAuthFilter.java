package com.synccloud.filesync.webdav;

import com.synccloud.filesync.config.WebDavProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Base64;

/**
 * WebDAV Basic Auth 过滤器
 * 仅拦截 /webdav/* 路径
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class WebDavAuthFilter extends OncePerRequestFilter {

    private final WebDavProperties webDavProperties;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {

        String path = request.getRequestURI();
        // 只认 WebDAV 服务端自身的 /webdav、/webdav/** 前缀。
        // 旧写法 path.contains("/webdav") 会把 /api/reader/backup/webdav* 这类只是名字里
        // 带 webdav 的业务接口也拦下来要 Basic 认证，导致 Reader「WebDAV 备份」返回 401。
        // contextPath 配置为 /api，先剥掉再判断，避免误伤 /api/reader/... 等接口。
        String contextPath = request.getContextPath();
        String relative = (contextPath != null && !contextPath.isEmpty() && path.startsWith(contextPath))
                ? path.substring(contextPath.length()) : path;
        boolean webDavEndpoint = relative.equals("/webdav") || relative.startsWith("/webdav/");
        if (!webDavEndpoint || relative.startsWith("/webdav/config")) {
            filterChain.doFilter(request, response);
            return;
        }

        if (!webDavProperties.isEnabled()) {
            response.setStatus(HttpServletResponse.SC_NOT_FOUND);
            return;
        }

        // Intercept WebDAV OPTIONS before CORS filter strips DAV headers
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            response.setHeader("DAV", "1, 2");
            response.setHeader("Allow", "OPTIONS, GET, HEAD, PUT, DELETE, MKCOL, COPY, MOVE, PROPFIND");
            response.setHeader("MS-Author-Via", "DAV");
            response.setStatus(HttpServletResponse.SC_OK);
            return;
        }

        String authHeader = request.getHeader("Authorization");
        if (authHeader == null || !authHeader.startsWith("Basic ")) {
            sendUnauthorized(response);
            return;
        }

        try {
            String credentials = authHeader.substring(6);
            String decoded = new String(Base64.getDecoder().decode(credentials));
            int colonIndex = decoded.indexOf(':');
            if (colonIndex < 0) {
                sendUnauthorized(response);
                return;
            }
            String username = decoded.substring(0, colonIndex);
            String password = decoded.substring(colonIndex + 1);

            if (!webDavProperties.getUsername().equals(username)
                    || !webDavProperties.getPassword().equals(password)) {
                sendUnauthorized(response);
                return;
            }

            filterChain.doFilter(request, response);
        } catch (Exception e) {
            log.warn("WebDAV 认证失败", e);
            sendUnauthorized(response);
        }
    }

    private void sendUnauthorized(HttpServletResponse response) throws IOException {
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setHeader("WWW-Authenticate", "Basic realm=\"File Sync WebDAV\"");
        response.setContentType("text/plain");
        response.getWriter().write("Unauthorized");
    }
}
