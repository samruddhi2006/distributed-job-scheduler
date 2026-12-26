package com.samruddhi.scheduler.scheduler;

import com.samruddhi.scheduler.entity.IntervalUnit;
import com.samruddhi.scheduler.entity.Job;
import com.samruddhi.scheduler.entity.ScheduleType;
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

    @Test
    void intervalSlotAdvancesByElapsedDurationAndKeysByUtcInstant() {
        Instant after = Instant.parse("2026-10-13T00:00:00Z");
        var first = gen.nextIntervalSlot(IntervalUnit.MINUTES, 5, ZoneId.of("UTC"), after).orElseThrow();
        assertEquals(Instant.parse("2026-10-13T00:05:00Z"), first.slot().toInstant());
        assertEquals("interval:UTC:20261013T000500", first.occurrenceKey());

        var next = gen.nextIntervalSlot(IntervalUnit.MINUTES, 5, ZoneId.of("UTC"),
                first.slot().toInstant()).orElseThrow();
        assertEquals("interval:UTC:20261013T001000", next.occurrenceKey());
    }

    @Test
    void intervalIsDeterministicAndAnchoredOnPreviousSlot() {
        Instant after = Instant.parse("2026-10-13T00:00:00Z");
        var a = gen.nextIntervalSlot(IntervalUnit.HOURS, 2, NY, after).orElseThrow();
        var b = gen.nextIntervalSlot(IntervalUnit.HOURS, 2, NY, after).orElseThrow();
        assertEquals(a.slot().toInstant(), b.slot().toInstant());
        assertEquals(a.occurrenceKey(), b.occurrenceKey());
        assertEquals(Instant.parse("2026-10-13T02:00:00Z"), a.slot().toInstant());
        assertTrue(a.occurrenceKey().startsWith("interval:America/New_York:"));
    }

    @Test
    void intervalSubSecondCursorStillAdvancesStrictly() {
        Instant after = Instant.parse("2026-10-13T00:00:00.700Z");
        var slot = gen.nextIntervalSlot(IntervalUnit.SECONDS, 1, ZoneId.of("UTC"), after).orElseThrow();
        assertEquals(Instant.parse("2026-10-13T00:00:01Z"), slot.slot().toInstant());
        assertTrue(slot.slot().toInstant().isAfter(after));
    }

    @Test
    void invalidIntervalYieldsEmpty() {
        assertTrue(gen.nextIntervalSlot(IntervalUnit.SECONDS, 0, ZoneId.of("UTC"), Instant.now()).isEmpty());
        assertTrue(gen.nextIntervalSlot(null, 5, ZoneId.of("UTC"), Instant.now()).isEmpty());
        assertTrue(gen.nextIntervalSlot(IntervalUnit.DAYS, 100_000, ZoneId.of("UTC"), Instant.now()).isEmpty());
    }

    @Test
    void nextSlotForDispatchesByScheduleType() {
        Instant after = Instant.parse("2026-10-13T00:00:00Z");
        Job cron = Job.builder().scheduleType(ScheduleType.CRON)
                .scheduleExpression("0 */5 * * * *").timezone("UTC").build();
        Job interval = Job.builder().scheduleType(ScheduleType.INTERVAL)
                .intervalValue(15).intervalUnit(IntervalUnit.MINUTES).timezone("UTC").build();
        Job once = Job.builder().scheduleType(ScheduleType.ONCE).timezone("UTC").build();

        assertTrue(gen.nextSlotFor(cron, after).orElseThrow().occurrenceKey().startsWith("cron:UTC:"));
        assertEquals(Instant.parse("2026-10-13T00:15:00Z"),
                gen.nextSlotFor(interval, after).orElseThrow().slot().toInstant());
        assertTrue(gen.nextSlotFor(once, after).isEmpty());
    }

    @Test
    void cronCalendarBoundariesCoverLeapYearMonthAndWeek() {
        // Leap day 2024-02-29.
        var leap = gen.nextSlot("0 0 0 29 2 *", ZoneId.of("UTC"),
                Instant.parse("2024-02-01T00:00:00Z")).orElseThrow();
        assertEquals("2024-02-29T00:00:00Z", leap.slot().toInstant().toString());
        // Month rollover from Jan 31 to Feb 1.
        var month = gen.nextSlot("0 0 0 1 * *", ZoneId.of("UTC"),
                Instant.parse("2026-01-31T12:00:00Z")).orElseThrow();
        assertEquals("2026-02-01T00:00:00Z", month.slot().toInstant().toString());
        // Weekly Monday slot after a Monday midday resolves to next Monday.
        var monday = gen.nextSlot("0 0 0 * * MON", ZoneId.of("UTC"),
                Instant.parse("2024-01-01T12:00:00Z")).orElseThrow();
        assertEquals("2024-01-08T00:00:00Z", monday.slot().toInstant().toString());
    }

    /** Helper kept explicit so the overlap instant is self-documenting. */
    static final class ZonedDateTimeOrder {
        static Instant nyMidnightBeforeOverlap() {
            // 2026-11-01T00:00 EDT == 04:00Z
            return Instant.parse("2026-11-01T04:00:00Z");
        }
    }
}
