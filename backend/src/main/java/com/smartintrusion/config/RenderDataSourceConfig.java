package com.smartintrusion.config;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.core.env.Environment;

import javax.sql.DataSource;

/**
 * Active only when a DATABASE_URL environment variable exists (Render Blueprint).
 * Local development keeps using spring.datasource.* defaults.
 */
@Configuration
@ConditionalOnProperty(name = "DATABASE_URL")
public class RenderDataSourceConfig {

    @Bean
    @Primary
    public DataSource dataSource(Environment environment, DataSourceProperties properties) {
        PostgresUrlParser.Credentials credentials =
                PostgresUrlParser.parse(environment.getProperty("DATABASE_URL", ""));

        if (credentials == null) {
            return properties.initializeDataSourceBuilder().build();
        }

        HikariConfig hikari = new HikariConfig();
        hikari.setPoolName("RenderPostgresPool");
        hikari.setJdbcUrl(credentials.jdbcUrl());
        hikari.setUsername(credentials.username());
        hikari.setPassword(credentials.password());
        hikari.setMaximumPoolSize(5);
        return new HikariDataSource(hikari);
    }
}
