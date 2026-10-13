package com.samruddhi.scheduler.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Regression test for the context failure
 * "No qualifying bean of type 'com.fasterxml.jackson.databind.ObjectMapper'".
 *
 * <p>Spring Boot 4 auto-configures a {@code tools.jackson.databind.ObjectMapper}
 * (Jackson 3), not a FasterXML Jackson 2 mapper. This test proves the
 * auto-configured bean exists and that Java-time values serialize as ISO-8601
 * strings per {@code spring.jackson.datatype.datetime.write-dates-as-timestamps}.
 */
class JacksonAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(JacksonAutoConfiguration.class))
            .withPropertyValues("spring.jackson.datatype.datetime.write-dates-as-timestamps=false");

    @Test
    void autoConfiguredObjectMapperBeanExists() {
        runner.run(context -> assertNotNull(
                context.getBean(ObjectMapper.class),
                "Boot 4 must auto-configure a tools.jackson ObjectMapper"));
    }

    @Test
    void localDateTimeSerializesAsIsoString() {
        runner.run(context -> {
            ObjectMapper mapper = context.getBean(ObjectMapper.class);
            LocalDateTime value = LocalDateTime.of(2026, 10, 13, 15, 4, 5);
            assertEquals("\"2026-10-13T15:04:05\"", mapper.writeValueAsString(value));
            assertEquals(value, mapper.readValue("\"2026-10-13T15:04:05\"", LocalDateTime.class));
        });
    }
}
