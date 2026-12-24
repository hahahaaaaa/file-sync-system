package com.synccloud.filesync.controller;

import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.service.PageAccessService;
import com.synccloud.filesync.service.PageAccessService.Result;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/page-access")
@RequiredArgsConstructor
public class PageAccessController {
    private static final String COOKIE = "fss_page_device";
    private final PageAccessService service;

    @GetMapping("/status")
    public ApiResponse<Result> status(@CookieValue(name = COOKIE, required = false) String device,
                                      @RequestHeader(name = "X-Page-Session", required = false) String tab,
                                      HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        return ApiResponse.success(new Result(service.status(device, tab), null));
    }

    public record Verification(String password, boolean remember) {
        @Override public String toString() { return "Verification[redacted]"; }
    }

    @PostMapping(value = "/verify", consumes = "application/json")
    public ApiResponse<Result> verify(@RequestBody Verification body, HttpServletRequest request,
                                      HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        Result result = service.verify(body.password(), body.remember(), request.getRemoteAddr());
        if (body.remember() && result.token() != null) {
            ResponseCookie cookie = ResponseCookie.from(COOKIE, result.token())
                    .httpOnly(true).sameSite("Strict")
                    .secure(request.isSecure() || "https".equalsIgnoreCase(request.getHeader("X-Forwarded-Proto"))
                            || request.getHeader("Origin") != null && request.getHeader("Origin").startsWith("https://"))
                    .path(request.getContextPath() + "/page-access")
                    .maxAge(PageAccessService.REMEMBER_TTL).build();
            response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
            return ApiResponse.success(new Result(result.state(), null));
        }
        return ApiResponse.success(result);
    }
}
