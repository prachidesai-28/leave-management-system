package com.hrp.support;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

/** Fixes "now" at Monday 2026-10-19 10:00 IST so date-dependent rules are deterministic. */
@TestConfiguration
public class TestClockConfig {

    public static final Instant NOW = Instant.parse("2026-10-19T04:30:00Z");

    @Bean
    @Primary
    public Clock clock() {
        return Clock.fixed(NOW, ZoneOffset.UTC);
    }
}
