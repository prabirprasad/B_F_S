package com.blinkut.platform.config;

import com.zaxxer.hikari.HikariDataSource;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

import javax.sql.DataSource;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "DATABASE_URL")
public class RenderDataSourceConfiguration {

    @Bean
    @Primary
    DataSource renderDataSource(org.springframework.core.env.Environment environment) {
        String connection = environment.getRequiredProperty("DATABASE_URL");
        URI uri = URI.create(connection.replaceFirst("^postgres://", "postgresql://"));
        if (!"postgresql".equalsIgnoreCase(uri.getScheme())) {
            throw new IllegalArgumentException("DATABASE_URL must use the postgresql:// scheme");
        }
        String rawUserInfo = uri.getRawUserInfo();
        if (rawUserInfo == null || !rawUserInfo.contains(":")) {
            throw new IllegalArgumentException("DATABASE_URL must include username and password");
        }
        String[] credentials = rawUserInfo.split(":", 2);
        String jdbcUrl = "jdbc:postgresql://" + uri.getRawAuthority().substring(rawUserInfo.length() + 1)
                + uri.getRawPath() + (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery());

        HikariDataSource dataSource = new HikariDataSource();
        dataSource.setJdbcUrl(jdbcUrl);
        dataSource.setUsername(URLDecoder.decode(credentials[0].replace("+", "%2B"), StandardCharsets.UTF_8));
        dataSource.setPassword(URLDecoder.decode(credentials[1].replace("+", "%2B"), StandardCharsets.UTF_8));
        dataSource.setMaximumPoolSize(10);
        dataSource.setMinimumIdle(1);
        dataSource.setConnectionTimeout(10000);
        dataSource.setPoolName("blinkut-render-postgres");
        return dataSource;
    }
}
