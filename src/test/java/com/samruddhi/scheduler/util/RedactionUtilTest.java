package com.samruddhi.scheduler.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RedactionUtilTest {

    @Test
    void masksSecretKeyValues() {
        String masked = RedactionUtil.mask("call with password=hunter2 and api_key: ABC123");
        assertFalse(masked.contains("hunter2"));
        assertFalse(masked.contains("ABC123"));
        assertTrue(masked.contains("password=***"));
    }

    @Test
    void masksBearerTokens() {
        String masked = RedactionUtil.mask("Authorization: Bearer eyJhbGciOiJIUzI1NiJ9.payload");
        assertFalse(masked.contains("eyJhbGciOiJIUzI1NiJ9"));
        assertTrue(masked.contains("Bearer ***"));
    }

    @Test
    void leavesBenignTextAlone() {
        String text = "job=fetch-orders attempt=3 status=FAILED";
        assertEquals(text, RedactionUtil.mask(text));
    }

    @Test
    void truncatesLongInput() {
        String longText = "x".repeat(5000);
        String masked = RedactionUtil.mask(longText);
        assertTrue(masked.length() <= 2100);
        assertTrue(masked.endsWith("...[truncated]"));
    }

    @Test
    void nullSafe() {
        assertNull(RedactionUtil.mask(null));
    }
}
