package com.synccloud.filesync.config;

import com.fasterxml.jackson.core.StreamReadConstraints;
import org.springframework.boot.autoconfigure.jackson.Jackson2ObjectMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Jackson 读取限制。
 *
 * <p>Jackson 2.15 起默认把单个 JSON 字符串限制在 20MB。爬虫合并系列小说时，
 * 一篇文章的正文可能超过这个长度，导致后端在反序列化阶段直接抛
 * {@code StreamReadConstraints} 异常，整条采集任务失败。这里放宽到 64MB，
 * 作为兜底；worker 侧同时会裁剪重复的文章级正文，正常情况下远低于该上限。</p>
 */
@Configuration
public class JsonConfig {

    private static final int MAX_STRING_LENGTH = 64 * 1024 * 1024;

    @Bean
    public Jackson2ObjectMapperBuilderCustomizer jsonStreamReadConstraintsCustomizer() {
        return builder -> builder.postConfigurer(objectMapper -> objectMapper.getFactory()
                .setStreamReadConstraints(StreamReadConstraints.builder()
                        .maxStringLength(MAX_STRING_LENGTH)
                        .build()));
    }
}
