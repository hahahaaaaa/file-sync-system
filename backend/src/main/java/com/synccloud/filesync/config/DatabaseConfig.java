package com.synccloud.filesync.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.jdbc.DataSourceBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

import javax.sql.DataSource;

@Slf4j
@Configuration
@RequiredArgsConstructor
public class DatabaseConfig {
    
    private final DatabaseProperties databaseProperties;
    
    @Bean
    @Primary
    public DataSource dataSource() {
        String type = databaseProperties.getType();
        log.info("Initializing database with type: {}", type);
        
        return switch (type.toLowerCase()) {
            case "h2" -> createH2DataSource();
            case "sqlite" -> createSqliteDataSource();
            case "mysql" -> createMysqlDataSource();
            case "postgres", "postgresql" -> createPostgresDataSource();
            default -> throw new IllegalArgumentException(
                "Unsupported database type: " + type + ". Supported types: h2, sqlite, mysql, postgres"
            );
        };
    }
    
    private DataSource createH2DataSource() {
        String url = String.format("jdbc:h2:file:%s;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE",
            databaseProperties.getH2().getFilePath());
        
        return DataSourceBuilder.create()
            .driverClassName("org.h2.Driver")
            .url(url)
            .username("sa")
            .password("")
            .build();
    }
    
    private DataSource createSqliteDataSource() {
        String url = String.format("jdbc:sqlite:%s",
            databaseProperties.getSqlite().getFilePath());
        
        return DataSourceBuilder.create()
            .driverClassName("org.sqlite.JDBC")
            .url(url)
            .build();
    }
    
    private DataSource createMysqlDataSource() {
        DatabaseProperties.MysqlProperties mysql = databaseProperties.getMysql();
        String url = String.format("jdbc:mysql://%s:%d/%s?useSSL=%s&serverTimezone=UTC&allowPublicKeyRetrieval=true",
            mysql.getHost(),
            mysql.getPort(),
            mysql.getDatabase(),
            mysql.isUseSsl());
        
        return DataSourceBuilder.create()
            .driverClassName("com.mysql.cj.jdbc.Driver")
            .url(url)
            .username(mysql.getUsername())
            .password(mysql.getPassword())
            .build();
    }

    private DataSource createPostgresDataSource() {
        DatabaseProperties.PostgresProperties postgres = databaseProperties.getPostgres();
        String url = String.format("jdbc:postgresql://%s:%d/%s?ssl=%s",
            postgres.getHost(),
            postgres.getPort(),
            postgres.getDatabase(),
            postgres.isSsl());

        return DataSourceBuilder.create()
            .driverClassName("org.postgresql.Driver")
            .url(url)
            .username(postgres.getUsername())
            .password(postgres.getPassword())
            .build();
    }
}
