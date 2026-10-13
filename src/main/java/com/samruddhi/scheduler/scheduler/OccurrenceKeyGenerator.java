package com.samruddhi.scheduler.scheduler;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Optional;
import java.util.UUID;

/**
 * Deterministic occurrence identity for cron slots (correction 4).
 *
 * <p>Keys are wall-clock based: {@code cron:<zone>:<yyyyMMdd'T'HHmmss>}.
 * Wall-clock keying is deliberate: during a DST overlap the same wall time
 * occurs twice (different UTC instants, different epoch seconds), but both
 * schedulers derive the SAME key, so the run executes ONCE (I1). During a
 * DST gap the nonexistent wall time resolves forward; the key uses the cron
 * wall time so all schedulers agree.
 *
 * <p>Zone math: cron matching is zone-naive (wall clock); the wall time is
 * then resolved via {@link ZonedDateTime#ofLocal} — gaps shift forward by the
 * gap length, overlaps keep the earlier offset. Progress comparison always
 * uses UTC instants, so overlap's second occurrence never refires.
 */
@Component
public class OccurrenceKeyGenerator {

    private static final Logger log = LoggerFactory.getLogger(OccurrenceKeyGenerator.class);
    private static final DateTimeFormatter WALL = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss");

    public record Slot(ZonedDateTime slot, String occurrenceKey) {}

    /** Parses a zone id, falling back to UTC with a warning. */
    public ZoneId zoneOf(String zoneId) {
        if (zoneId == null || zoneId.isBlank()) return ZoneId.of("UTC");
        try {
            return ZoneId.of(zoneId.strip());
        } catch (Exception e) {
            log.warn("Invalid timezone '{}', falling back to UTC", zoneId);
            return ZoneId.of("UTC");
        }
    }

    /**
     * Next cron slot strictly after {@code afterExclusive}.
     *
     * @return empty when the expression has no future fire time
     */
    public Optional<Slot> nextSlot(String cronExpression, ZoneId zone, Instant afterExclusive) {
        CronExpression cron;
        try {
            cron = CronExpression.parse(cronExpression);
        } catch (Exception e) {
            log.warn("Invalid cron expression '{}'", cronExpression);
            return Optional.empty();
        }
        Instant cursor = afterExclusive;
        // Bounded iteration: robust to inclusive/exclusive next() semantics and
        // guarantees progress even if a resolved slot equals the cursor.
        for (int i = 0; i < 10; i++) {
            LocalDateTime cursorWall = LocalDateTime.ofInstant(cursor, zone);
            LocalDateTime wall = cron.next(cursorWall);
            if (wall == null) return Optional.empty();
            ZonedDateTime slot = ZonedDateTime.ofLocal(wall, zone, null);
            if (slot.toInstant().isAfter(afterExclusive)) {
                return Optional.of(new Slot(slot, cronKey(zone, wall)));
            }
            cursor = slot.toInstant().plusSeconds(1);
        }
        log.warn("Cron '{}' did not advance past {} in zone {}", cronExpression, afterExclusive, zone);
        return Optional.empty();
    }

    public String cronKey(ZoneId zone, LocalDateTime cronWall) {
        return "cron:" + zone.getId() + ":" + cronWall.format(WALL);
    }

    public String manualKey() {
        return "manual:" + UUID.randomUUID();
    }
}
