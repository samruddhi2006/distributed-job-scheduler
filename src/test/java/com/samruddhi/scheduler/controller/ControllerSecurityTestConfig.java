package com.samruddhi.scheduler.controller;

import com.samruddhi.scheduler.config.SecurityConfig;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;

/**
 * Applies the production security filter chains (HTTP Basic ADMIN + worker
 * token) to controller-slice tests so auth behavior is verified, not assumed.
 * Auto-detected for all {@code @WebMvcTest} classes in this package.
 */
@TestConfiguration
@EnableWebSecurity
@Import(SecurityConfig.class)
public class ControllerSecurityTestConfig {
}
