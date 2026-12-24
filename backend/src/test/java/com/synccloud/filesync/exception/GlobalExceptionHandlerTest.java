package com.synccloud.filesync.exception;

import com.synccloud.filesync.dto.ApiResponse;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GlobalExceptionHandlerTest {

    // 请求体解析失败（例如单个 JSON 字符串超过 Jackson 上限）要返回 400，
    // 而不是被 RuntimeException 兜底成 HTTP 200 + 「系统内部错误」。
    @Test
    void httpMessageNotReadableReturnsBadRequestWithRootCause() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/crawler/internal/articles");
        HttpMessageNotReadableException error = new HttpMessageNotReadableException(
                "JSON parse error",
                new IllegalStateException("String value length (20054016) exceeds the maximum allowed (20000000)"),
                null);

        ResponseEntity<ApiResponse<Void>> response = handler.handleHttpMessageNotReadableException(error, request);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertTrue(response.getBody() != null);
        assertFalse(response.getBody().isSuccess());
        assertTrue(response.getBody().getMessage().contains("String value length"));
        assertEquals("400", response.getBody().getErrorCode());
    }
}
