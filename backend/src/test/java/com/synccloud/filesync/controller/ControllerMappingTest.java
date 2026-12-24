package com.synccloud.filesync.controller;

import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.RequestMapping;

import java.io.IOException;
import java.lang.reflect.AnnotatedElement;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 防止「controller 再写 /api 前缀」回归。
 *
 * <p>应用配置了 {@code server.servlet.context-path=/api}，如果控制器类上又写
 * {@code @RequestMapping("/api/xxx")}，实际路径会变成 {@code /api/api/xxx}，
 * 调用方按 {@code /api/xxx} 访问就会 404，并被 GlobalExceptionHandler 兜底成
 * 「系统繁忙，请稍后重试」500。</p>
 *
 * <p>2026-12-02 实际事故：worker 轮询 {@code GET /api/offline/network/status} 一直 500，
 * 同时 {@code /api/api/offline/network/status} 返回 200。涉及 OfflineController、
 * FileWatchController、TransferProgressController 三个类。</p>
 */
class ControllerMappingTest {

    private static final Path CONTROLLER_DIR = Paths.get("src/main/java/com/synccloud/filesync/controller");

    @Test
    void controllerClassMappingMustNotRepeatContextPath() throws IOException {
        List<String> offenders = new ArrayList<>();
        try (Stream<Path> files = Files.walk(CONTROLLER_DIR)) {
            for (Path file : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                String source = Files.readString(file, StandardCharsets.UTF_8);
                // 只检查类级注解：取 @RequestMapping 之后紧跟的字符串字面量
                for (String mapping : classLevelMappings(source)) {
                    if (mapping.equals("/api") || mapping.startsWith("/api/")) {
                        offenders.add(file.getFileName() + " -> " + mapping);
                    }
                }
            }
        }
        assertTrue(offenders.isEmpty(),
                "控制器类上的 @RequestMapping 不能带 /api 前缀（context-path 已是 /api），违规：" + offenders);
    }

    /**
     * 粗略提取「类级」@RequestMapping 的值：类级注解出现在 package/import 之后、
     * 且后面紧跟 class 声明。方法级映射这里故意不检查（它们本来就是相对路径）。
     */
    private List<String> classLevelMappings(String source) {
        List<String> mappings = new ArrayList<>();
        int classIndex = source.indexOf("public class ");
        if (classIndex < 0) {
            return mappings;
        }
        String header = source.substring(0, classIndex);
        int idx = 0;
        while ((idx = header.indexOf("@RequestMapping(", idx)) >= 0) {
            int start = header.indexOf('"', idx);
            int end = header.indexOf('"', start + 1);
            if (start > 0 && end > start) {
                mappings.add(header.substring(start + 1, end));
            }
            idx = end > 0 ? end : idx + 1;
        }
        return mappings;
    }

    /**
     * 直接反射校验：所有已加载的 controller 类，类级 @RequestMapping 不得以 /api 开头。
     * 与上面的源码扫描互为补充。
     */
    @Test
    void loadedControllersMustNotRepeatContextPath() {
        Class<?>[] controllers = {
                OfflineController.class,
                FileWatchController.class,
                TransferProgressController.class,
        };
        List<String> offenders = new ArrayList<>();
        for (Class<?> type : controllers) {
            String mapping = classMapping(type);
            if (mapping != null && (mapping.equals("/api") || mapping.startsWith("/api/"))) {
                offenders.add(type.getSimpleName() + " -> " + mapping);
            }
        }
        assertTrue(offenders.isEmpty(), "类级映射不能带 /api 前缀：" + offenders);
    }

    private String classMapping(AnnotatedElement element) {
        RequestMapping mapping = element.getAnnotation(RequestMapping.class);
        if (mapping == null || mapping.value().length == 0) {
            return null;
        }
        return mapping.value()[0];
    }
}
