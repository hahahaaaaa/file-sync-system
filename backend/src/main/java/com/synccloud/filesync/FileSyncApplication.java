package com.synccloud.filesync;

import com.synccloud.filesync.service.OAuthService;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 115 网盘文件同步与排重管理系统
 * 主应用程序入口
 */
@SpringBootApplication
@EnableCaching
@EnableAsync
@EnableScheduling
public class FileSyncApplication {
    
    public static void main(String[] args) {
        SpringApplication.run(FileSyncApplication.class, args);
    }
    
    /**
     * 应用启动后自动激活所有账户
     */
    @Bean
    public CommandLineRunner autoActivateAccounts(OAuthService oauthService) {
        return args -> {
            try {
                Thread.sleep(2000); // 等待应用完全启动
                log.info("应用启动完成，开始自动激活账户...");
                oauthService.autoActivateAllAccounts();
            } catch (Exception e) {
                log.error("自动激活账户失败", e);
            }
        };
    }
    
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(FileSyncApplication.class);
}
