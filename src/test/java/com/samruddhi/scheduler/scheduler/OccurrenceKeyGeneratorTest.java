package com.samruddhi.scheduler.scheduler;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.*;

class OccurrenceKeyGeneratorTest {

    private final OccurrenceKeyGenerator gen = new OccurrenceKeyGenerator();
    private static final ZoneId NY = ZoneId.of("America/New_York");

    @Test
    void sameInputYieldsSameKey() {
        Instant after = Instant.parse("2026-10-13T00:00:00Z");
        var a = gen.nextSlot("0 */5 * * * *", ZoneId.of("UTC"), after).orElseThrow();
        var b = gen.nextSlot("0 */5 * * * *", ZoneId.of("UTC"), after).orElseThrow();
        assertEquals(a.occurrenceKey(), b.occurrenceKey());
        assertTrue(a.occurrenceKey().startsWith("cron:UTC:"));
    }

    @Test
    void dstOverlapRunsOnce() {
        // 2026-11-01 01:30 happens twice in America/New_York (EDT then EST).
        Instant before = ZonedDateTimeOrder.nyMidnightBeforeOverlap();
        var first = gen.nextSlot("0 30 1 * * *", NY, before).orElseThrow();
        assertEquals("cron:America/New_York:20261101T013000", first.occurrenceKey());
        // Earlier offset (EDT, -04:00) wins for the ambiguous wall time.
        assertEquals(ZoneOffset.of("-04:00"), first.slot().getOffset());

        // Advancing past the first occurrence must NOT yield the second 01:30 (EST):
        // the wall-clock iteration moves to the next day.
        var second = gen.nextSlot("0 30 1 * * *", NY, first.slot().toInstant()).orElseThrow();
        assertEquals("2026-11-02", second.slot().toLocalDate().toString());
        assertNotEquals(first.occurrenceKey(), second.occurrenceKey());
    }

    @Test
    void dstGapResolvesForward() {
        // 2026-03-08 02:30 does not exist in America/New_York (springs to 03:00 EDT).
        Instant before = Instant.parse("2026-03-08T05:00:00Z");
        var slot = gen.nextSlot("0 30 2 * * *", NY, before).orElseThrow();
        assertEquals(ZoneOffset.of("-04:00"), slot.slot().getOffset());
        assertEquals("2026-03-08", slot.slot().toLocalDate().toString());
        // Key uses the cron wall time so every scheduler agrees.
        assertEquals("cron:America/New_York:20260308T023000", slot.occurrenceKey());
    }

    @Test
    void invalidZoneFallsBackToUtc() {
        assertEquals(ZoneId.of("UTC"), gen.zoneOf("Mars/Olympus"));
        assertEquals(ZoneId.of("UTC"), gen.zoneOf(null));
        assertEquals(NY, gen.zoneOf("America/New_York"));
    }

    @Test
    void invalidCronYieldsEmpty() {
        assertTrue(gen.nextSlot("not-a-cron", ZoneId.of("UTC"), Instant.now()).isEmpty());
    }

    /** Helper kept explicit so the overlap instant is self-documenting. */
    static final class ZonedDateTimeOrder {
        static Instant nyMidnightBeforeOverlap() {
            // 2026-11-01T00:00 EDT == 04:00Z
            return Instant.parse("2026-11-01T04:00:00Z");
        }
    }
}
