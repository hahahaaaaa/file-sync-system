package com.synccloud.filesync.reader.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** G26: 引擎调用走独立线程池，不占 Tomcat 线程；固定 16 线程、有界队列 200、AbortPolicy。 */
@Configuration
public class ReaderEngineExecutorConfig {

    @Bean(name = "readerEngineExecutor", destroyMethod = "shutdown")
    public ExecutorService readerEngineExecutor() {
        return new ThreadPoolExecutor(
                16, 16, 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(200),
                r -> {
                    Thread t = new Thread(r, "reader-engine-" + System.nanoTime());
                    t.setDaemon(false);
                    return t;
                },
                new ThreadPoolExecutor.AbortPolicy());
    }
}
