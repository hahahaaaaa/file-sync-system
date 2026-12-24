package com.synccloud.filesync.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;

import static org.junit.jupiter.api.Assertions.assertEquals;

class JsonConfigTest {

    // 系列小说合并后的正文可能超过 Jackson 默认的 20MB 字符串上限，
    // 这里确认自定义 ObjectMapper 把上限放宽到 64MB。
    @Test
    void customizerRaisesJacksonMaxStringLength() {
        Jackson2ObjectMapperBuilder builder = new Jackson2ObjectMapperBuilder();
        new JsonConfig().jsonStreamReadConstraintsCustomizer().customize(builder);

        ObjectMapper mapper = builder.build();

        assertEquals(64 * 1024 * 1024, mapper.getFactory().streamReadConstraints().getMaxStringLength());
    }
}
