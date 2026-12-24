package com.synccloud.filesync.reader.config;

import io.legado.app.bridge.ReaderEngineFacade;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** G20/G24: 注入内核缓存目录并安装 Rhino 沙箱（5000 万指令 + ClassShutter）。 */
@Slf4j
@Component
public class ReaderEngineInitializer {

    @Value("${reader.engine.cache-dir:./data/reader-engine/cache}")
    private String cacheDir;

    @PostConstruct
    public void init() {
        ReaderEngineFacade.install(cacheDir);
        log.info("reader 引擎已初始化 cacheDir={} rhinoInstructionLimit=50000000", cacheDir);
    }
}
