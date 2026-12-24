package com.synccloud.filesync.config;

import lombok.RequiredArgsConstructor;
import org.springframework.boot.jdbc.DataSourceBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

import javax.sql.DataSource;

@Configuration
@RequiredArgsConstructor
public class DatabaseConfig {

    private final DatabaseProperties databaseProperties;

    @Bean
    @Primary
    public DataSource dataSource() {
        String type = databaseProperties.getType().trim();
        if (!"postgres".equalsIgnoreCase(type) && !"postgresql".equalsIgnoreCase(type)) {
            throw new IllegalArgumentException("Unsupported database type: " + type + ". Only PostgreSQL is supported.");
        }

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
