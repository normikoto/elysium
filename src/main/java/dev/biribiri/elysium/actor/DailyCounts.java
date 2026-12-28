package dev.biribiri.elysium.actor;

import org.springframework.jdbc.core.ResultSetExtractor;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;

/**
 * How many of something there were on each UTC day, for the admin API's measures.
 *
 * @param total how many there were altogether, which isn't the days' sum when the same account counts on several days, or
 *              when what was counted isn't limited to those days
 * @param byDay the days that have any
 */
public record DailyCounts(long total, Map<LocalDate, Long> byDay) {

    /**
     * Reads what {@link #sql} selects.
     */
    public static final ResultSetExtractor<DailyCounts> EXTRACTOR = rs -> {
        var total = 0L;
        var byDay = new HashMap<LocalDate, Long>();
        while (rs.next()) {
            var day = rs.getObject("day", LocalDate.class);
            if (day == null) {
                total = rs.getLong("n");
            } else {
                byDay.put(day, rs.getLong("n"));
            }
        }
        return new DailyCounts(total, Map.copyOf(byDay));
    };

    public long on(LocalDate day) {
        return byDay.getOrDefault(day, 0L);
    }

    /**
     * A query for the counts, by day and altogether.
     *
     * @param aggregate what to count, over rows named {@code x}
     * @param rows      a query for the rows, with a {@code day}. Rows whose day is null only count in the total.
     */
    public static String sql(String aggregate, String rows) {
        return "SELECT x.day, " + aggregate + " AS n FROM (" + rows + ") x GROUP BY GROUPING SETS ((x.day), ())"
                + " HAVING GROUPING(x.day) = 1 OR x.day IS NOT NULL";
    }
}
