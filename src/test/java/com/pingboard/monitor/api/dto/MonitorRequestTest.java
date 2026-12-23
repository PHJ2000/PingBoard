package com.pingboard.monitor.api.dto;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import java.util.Collections;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class MonitorRequestTest {
    private static final ValidatorFactory FACTORY = Validation.buildDefaultValidatorFactory();
    private static final String URL = "https://example.com";

    @AfterAll
    static void close() {
        FACTORY.close();
    }

    static Stream<Arguments> fields() {
        return Stream.of(
                Arguments.of("a".repeat(100), "https://" + "a".repeat(492), 30, "e".repeat(30),
                        Collections.nCopies(20, "t".repeat(50)), true),
                Arguments.of("서비스", "http://example.com", 3600, "dev", null, true),
                Arguments.of(" ", URL, 60, "dev", List.of(), false),
                Arguments.of("a".repeat(101), URL, 60, "dev", List.of(), false),
                Arguments.of("앱", "ftp://example.com", 60, "dev", List.of(), false),
                Arguments.of("앱", "https://" + "a".repeat(493), 60, "dev", List.of(), false),
                Arguments.of("앱", URL, null, "dev", List.of(), false),
                Arguments.of("앱", URL, 29, "dev", List.of(), false),
                Arguments.of("앱", URL, 3601, "dev", List.of(), false),
                Arguments.of("앱", URL, 60, " ", List.of(), false),
                Arguments.of("앱", URL, 60, "e".repeat(31), List.of(), false),
                Arguments.of("앱", URL, 60, "dev", Collections.nCopies(21, "tag"), false),
                Arguments.of("앱", URL, 60, "dev", List.of("  "), false),
                Arguments.of("앱", URL, 60, "dev", List.of("t".repeat(51)), false));
    }

    @ParameterizedTest
    @MethodSource("fields")
    void createAndUpdateEnforceTheSameLimits(String name, String url, Integer interval,
                                             String environment, List<String> tags, boolean valid) {
        var validator = FACTORY.getValidator();
        var create = new CreateMonitorRequest(name, url, interval, environment, tags);
        var update = new UpdateMonitorRequest(name, url, interval, environment, tags);
        assertThat(validator.validate(create).isEmpty()).isEqualTo(valid);
        assertThat(validator.validate(update).isEmpty()).isEqualTo(valid);
    }
}
