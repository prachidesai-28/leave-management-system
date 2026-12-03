package com.hrp.platform.common;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

@Configuration
public class TimeConfig {

    /** Injectable clock so date-sensitive business rules are deterministic in tests. */
    @Bean
    @ConditionalOnMissingBean
    public Clock clock() {
        // Real time everywhere; the demo seeder may shift it on its own thread to record past history.
        return new ShiftableClock(Clock.systemUTC());
    }

    @Bean
    public Json json(ObjectMapper mapper) {
        return new Json(mapper);
    }
}
