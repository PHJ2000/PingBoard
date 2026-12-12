package com.pingboard.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class RenderPostgresDataSourceConfigTest {

    @Test
    void parsesRenderStylePostgresUrlIntoJdbcUrlAndCredentials() {
        RenderPostgresDataSourceConfig.ParsedPostgresUrl parsed =
                RenderPostgresDataSourceConfig.ParsedPostgresUrl.parse(
                        "postgresql://pingboard:secret@dpg-abc123-a/pingboard");

        assertThat(parsed.jdbcUrl()).isEqualTo("jdbc:postgresql://dpg-abc123-a:5432/pingboard");
        assertThat(parsed.username()).isEqualTo("pingboard");
        assertThat(parsed.password()).isEqualTo("secret");
    }

    @Test
    void preservesConnectionOptionsAndDecodesCredentialsWithoutLoggingThem() {
        var result = RenderPostgresDataSourceConfig.ParsedPostgresUrl.parse(
                "postgres://test:a%3Ab+c@localhost:5433/service?sslmode=verify-full");
        assertThat(result.jdbcUrl()).isEqualTo("jdbc:postgresql://localhost:5433/service?sslmode=verify-full");
        assertThat(result.password()).isEqualTo("a:b+c");
        assertThat(result.toString()).doesNotContain("a:b+c");
    }
}
