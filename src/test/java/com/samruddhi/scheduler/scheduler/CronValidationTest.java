package com.samruddhi.scheduler.scheduler;

import org.junit.jupiter.api.Test;
import org.springframework.scheduling.support.CronExpression;

import static org.junit.jupiter.api.Assertions.*;

class CronValidationTest {

    @Test
    void validCronAccepted() {
        assertTrue(CronExpression.isValidExpression("0 */5 * * * *"));
        assertTrue(CronExpression.isValidExpression("*/10 * * * * *"));
    }

    @Test
    void invalidCronRejected() {
        assertFalse(CronExpression.isValidExpression("not-a-cron"));
        assertFalse(CronExpression.isValidExpression(""));
        assertFalse(CronExpression.isValidExpression(null));
    }
}
