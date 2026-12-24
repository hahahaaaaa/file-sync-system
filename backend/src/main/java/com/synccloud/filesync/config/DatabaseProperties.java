package com.synccloud.filesync.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "database")
public class DatabaseProperties {

    private String type = "postgres";

    private PostgresProperties postgres = new PostgresProperties();

    @Data
    public static class PostgresProperties {
        private String host = "localhost";
        private int port = 5432;
        private String database = "filesync";
        private String username = "filesync";
        private String password = "";
        private boolean ssl = false;
    }
}
