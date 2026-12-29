package dev.biribiri.elysium.actor;

import org.springframework.jdbc.core.RowMapper;

/**
 * How many of something there are for one value, such as a server or language, in a list that has the most first.
 */
public record RankedCount(String key, long count) {

    /**
     * Reads a query's {@code key} and {@code n}.
     */
    public static final RowMapper<RankedCount> MAPPER = (rs, _) -> new RankedCount(rs.getString("key"), rs.getLong("n"));
}
