package dev.biribiri.elysium.actor;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;

/**
 * The UTC days that something is counted over, both ends included.
 */
public record DayRange(LocalDate from, LocalDate to) {

    /**
     * @throws IllegalArgumentException if it ends before it starts
     */
    public DayRange {
        if (to.isBefore(from)) {
            throw new IllegalArgumentException("The range ends before it starts");
        }
    }

    public OffsetDateTime start() {
        return from.atStartOfDay().atOffset(ZoneOffset.UTC);
    }

    /**
     * When the range is over, which isn't in it.
     */
    public OffsetDateTime end() {
        return to.plusDays(1).atStartOfDay().atOffset(ZoneOffset.UTC);
    }

    public List<LocalDate> days() {
        return from.datesUntil(to.plusDays(1)).toList();
    }

    /**
     * The range of the same length that ends the day before this one starts, to compare with.
     */
    public DayRange previous() {
        var length = ChronoUnit.DAYS.between(from, to) + 1;
        return new DayRange(from.minusDays(length), to.minusDays(length));
    }

    /**
     * SQL for the UTC day of a timestamp, or null if it isn't in the range, which {@code :start} and {@code :end} hold.
     *
     * @param column a {@code timestamptz} column
     */
    public static String dayOf(String column) {
        return "CASE WHEN " + within(column) + " THEN (" + column + " AT TIME ZONE 'UTC')::date END";
    }

    /**
     * SQL for whether a timestamp is in the range, which {@code :start} and {@code :end} hold.
     *
     * @param column a {@code timestamptz} column
     */
    public static String within(String column) {
        return column + " >= :start AND " + column + " < :end";
    }
}
