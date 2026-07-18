package com.synccloud.filesync.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "database")
public class DatabaseProperties {
    
    private String type = "h2"; // 默认 H2
    
    private H2Properties h2 = new H2Properties();
    private SqliteProperties sqlite = new SqliteProperties();
    private MysqlProperties mysql = new MysqlProperties();
    private PostgresProperties postgres = new PostgresProperties();
    
    @Data
    public static class H2Properties {
        private String filePath = "./data/filesync";
    }
    
    @Data
    public static class SqliteProperties {
        private String filePath = "./data/filesync.db";
    }
    
    @Data
    public static class MysqlProperties {
        private String host = "localhost";
        private int port = 3306;
        private String database = "filesync";
        private String username = "root";
        private String password = "";
        private boolean useSsl = false;
    }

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
