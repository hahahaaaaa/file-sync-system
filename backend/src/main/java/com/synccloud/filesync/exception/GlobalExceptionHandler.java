package com.synccloud.filesync.exception;

import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.reader.service.ReaderEngineException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.BindException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;

import java.io.IOException;
import java.util.stream.Collectors;

/**
 * 全局异常处理器
 * 统一处理系统中的各类异常，并返回统一的 JSON 格式
 * 
 * @author Architect
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static <T> ResponseEntity<ApiResponse<T>> json(ApiResponse<T> body, HttpStatus status) {
        return ResponseEntity
                .status(status)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body);
    }

    /**
     * 处理自定义业务异常
     */
    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ApiResponse<Void>> handleBusinessException(BusinessException e, HttpServletRequest request) {
        if (e instanceof Cloud115AccountIssueException ce) {
            return json(ApiResponse.error(ce.getMessage(), ce.getErrorCode()), HttpStatus.OK);
        }
        return json(ApiResponse.error(e.getMessage()), HttpStatus.OK);
    }

    /**
     * G25/G36: reader 引擎错误码必须透传到前端（BLOCKED / AUTH / PROFILE_* / ENGINE_TIMEOUT）。
     */
    @ExceptionHandler(ReaderEngineException.class)
    public ResponseEntity<ApiResponse<Void>> handleReaderEngineException(ReaderEngineException e, HttpServletRequest request) {
        log.warn("reader 引擎请求失败 [{}] code={} message={}", request.getRequestURI(), e.getErrorCode(), e.getMessage());
        return json(ApiResponse.error(e.getMessage(), e.getErrorCode()), HttpStatus.OK);
    }

    /**
     * 处理运行时异常 (兜底业务异常)
     */
    @ExceptionHandler(RuntimeException.class)
    public ResponseEntity<ApiResponse<Void>> handleRuntimeException(RuntimeException e, HttpServletRequest request) {
        log.error("未预期的运行时异常 [{}]", request.getRequestURI(), e);
        return json(ApiResponse.error("系统内部错误"), HttpStatus.OK);
    }

    /**
     * 防御：路径变量类型不匹配（典型是前端拿到失效路由参数后请求 {@code /novels/NaN/reading-progress}）。
     * 这类请求是调用方数据问题，记 warn + 返回 400，不要落到「未预期的运行时异常」里污染 ERROR 日志。
     */
    @ExceptionHandler(org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ApiResponse<Void>> handleMethodArgumentTypeMismatch(
            org.springframework.web.method.annotation.MethodArgumentTypeMismatchException e, HttpServletRequest request) {
        log.warn("路径参数类型不匹配 [{}] name={} value={}", request.getRequestURI(), e.getName(), e.getValue());
        return json(ApiResponse.error("路径参数格式错误: " + e.getName() + "=" + e.getValue(), "400"),
                HttpStatus.BAD_REQUEST);
    }

    /**
     * 处理请求体无法解析（JSON 语法错误、字段类型不符、单个字符串超过 Jackson 上限等）。
     * 这类错误属于调用方数据问题，返回 400 让爬虫把它记为该条失败，而不是笼统的「系统内部错误」。
     */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiResponse<Void>> handleHttpMessageNotReadableException(HttpMessageNotReadableException e, HttpServletRequest request) {
        log.warn("请求体解析失败 [{}]: {}", request.getRequestURI(), e.getMessage());
        return json(ApiResponse.error("请求体解析失败: " + rootCauseMessage(e), "400"), HttpStatus.BAD_REQUEST);
    }

    private static String rootCauseMessage(Throwable error) {
        Throwable cause = error;
        while (cause.getCause() != null && cause.getCause() != cause) {
            cause = cause.getCause();
        }
        String message = cause.getMessage();
        if (message == null || message.isBlank()) {
            message = cause.getClass().getSimpleName();
        }
        return message.length() > 500 ? message.substring(0, 500) : message;
    }

    /**
     * 处理参数校验异常 (Spring Validation)
     */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiResponse<Void>> handleMethodArgumentNotValidException(MethodArgumentNotValidException e, HttpServletRequest request) {
        String message = e.getBindingResult().getFieldErrors().stream()
                .map(error -> error.getField() + ": " + error.getDefaultMessage())
                .collect(Collectors.joining("; "));
        return json(ApiResponse.error("参数校验失败: " + message, "400"), HttpStatus.BAD_REQUEST);
    }

    /**
     * 处理参数绑定异常
     */
    @ExceptionHandler(BindException.class)
    public ResponseEntity<ApiResponse<Void>> handleBindException(BindException e, HttpServletRequest request) {
        String message = e.getBindingResult().getAllErrors().stream()
                .map(error -> error.getDefaultMessage())
                .collect(Collectors.joining("; "));
        return json(ApiResponse.error("参数绑定失败: " + message, "400"), HttpStatus.BAD_REQUEST);
    }

    /**
     * 处理约束违反异常 (JSR-303)
     */
    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ApiResponse<Void>> handleConstraintViolationException(ConstraintViolationException e, HttpServletRequest request) {
        log.warn("约束违反 [{}]: {}", request.getRequestURI(), e.getMessage());
        return json(ApiResponse.error("请求参数错误: " + e.getMessage(), "400"), HttpStatus.BAD_REQUEST);
    }


    /**
     * 处理客户端断开连接异常（如浏览器取消下载、关闭页面等）
     * 避免将 Broken pipe / Connection reset 记录为 ERROR
     */
    @ExceptionHandler(AsyncRequestNotUsableException.class)
    public ResponseEntity<ApiResponse<Void>> handleAsyncRequestNotUsableException(AsyncRequestNotUsableException e, HttpServletRequest request) {
        log.warn("客户端断开连接 [{}]: {}", request.getRequestURI(), e.getMessage());
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
    }

    /**
     * 处理 IO 异常中的连接中断（兜底客户端断开场景）
     */
    @ExceptionHandler(IOException.class)
    public ResponseEntity<ApiResponse<Void>> handleIOException(IOException e, HttpServletRequest request) {
        String msg = e.getMessage();
        if (msg != null) {
            String lowerMsg = msg.toLowerCase();
            if (lowerMsg.contains("broken pipe")
                || lowerMsg.contains("connection reset")
                || lowerMsg.contains("connection aborted")
                || lowerMsg.contains("an established connection was aborted")
                || lowerMsg.contains("remote host closed connection")
                || lowerMsg.contains("software caused connection abort")) {
                log.warn("客户端断开连接(IO) [{}]: {}", request.getRequestURI(), e.getMessage());
                return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
            }
        }
        log.error("IO 异常 [{}]: {}", request.getRequestURI(), e.getMessage(), e);
        return json(ApiResponse.error("文件传输失败", "500"), HttpStatus.INTERNAL_SERVER_ERROR);
    }

    /**
     * 处理所有其他未捕获的异常 (兜底)
     */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> handleException(Exception e, HttpServletRequest request) {
        log.error("系统内部异常 [{}]: {}", request.getRequestURI(), e.getMessage(), e);
        return json(ApiResponse.error("系统繁忙，请稍后重试", "500"), HttpStatus.INTERNAL_SERVER_ERROR);
    }
}
