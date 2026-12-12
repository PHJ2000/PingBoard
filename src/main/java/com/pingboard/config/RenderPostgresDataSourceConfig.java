package com.pingboard.config;

import com.zaxxer.hikari.HikariDataSource;
import java.net.URI;
import java.net.URISyntaxException;
import javax.sql.DataSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.util.StringUtils;

@Configuration
@Profile("postgres")
public class RenderPostgresDataSourceConfig {

    @Bean
    DataSource dataSource(org.springframework.core.env.Environment environment) {
        String rawUrl = environment.getProperty("spring.datasource.url");
        String explicitUsername = System.getenv("SPRING_DATASOURCE_USERNAME");
        String explicitPassword = System.getenv("SPRING_DATASOURCE_PASSWORD");
        String username = environment.getProperty("spring.datasource.username");
        String password = environment.getProperty("spring.datasource.password");
        String driverClassName = environment.getProperty("spring.datasource.driver-class-name", "org.postgresql.Driver");

        HikariDataSource dataSource = new HikariDataSource();
        dataSource.setDriverClassName(driverClassName);

        if (rawUrl != null && (rawUrl.startsWith("postgresql://") || rawUrl.startsWith("postgres://"))) {
            ParsedPostgresUrl parsed = ParsedPostgresUrl.parse(rawUrl);
            dataSource.setJdbcUrl(parsed.jdbcUrl());
            dataSource.setUsername(StringUtils.hasText(explicitUsername) ? explicitUsername : parsed.username());
            dataSource.setPassword(StringUtils.hasText(explicitPassword) ? explicitPassword : parsed.password());
            return dataSource;
        }

        dataSource.setJdbcUrl(rawUrl);
        dataSource.setUsername(username);
        dataSource.setPassword(password);
        return dataSource;
    }

    record ParsedPostgresUrl(String jdbcUrl, String username, String password) {
        private static String decode(String value) {
            return java.net.URLDecoder.decode(value.replace("+", "%2B"), java.nio.charset.StandardCharsets.UTF_8);
        }

        @Override
        public String toString() {
            return "ParsedPostgresUrl[redacted]";
        }

        static ParsedPostgresUrl parse(String rawUrl) {
            try {
                URI uri = new URI(rawUrl);
                if (uri.getHost() == null || uri.getRawPath().length() <= 1 || uri.getFragment() != null) {
                    throw new IllegalArgumentException("Invalid PostgreSQL connection string");
                }
                String userInfo = uri.getRawUserInfo();
                String[] credentials = userInfo == null ? new String[0] : userInfo.split(":", 2);
                String username = credentials.length > 0 ? decode(credentials[0]) : null;
                String password = credentials.length > 1 ? decode(credentials[1]) : null;
                int port = uri.getPort() == -1 ? 5432 : uri.getPort();
                String jdbcUrl = "jdbc:postgresql://" + uri.getHost() + ":" + port + uri.getRawPath()
                        + (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery());
                return new ParsedPostgresUrl(jdbcUrl, username, password);
            } catch (URISyntaxException ex) {
                throw new IllegalArgumentException("Invalid PostgreSQL connection string");
            }
        }
    }
}
