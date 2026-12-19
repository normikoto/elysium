package dev.biribiri.elysium.actor;

import org.jspecify.annotations.Nullable;

import java.util.Map;

/**
 * The SQL that {@link IdPage} and {@link NumberPage} share, so that pages by UUIDs and by numbers can't come to differ.
 */
final class PageCursors {
    private PageCursors() {
    }

    /**
     * Only adds a condition for a cursor that's given, because PostgreSQL can't determine the type of a null parameter.
     */
    static String cursors(String column, Map<String, Object> parameters, @Nullable Object maxId, @Nullable Object after) {
        var sql = new StringBuilder();
        if (maxId != null) {
            sql.append(" AND ").append(column).append(" < :maxId");
            parameters.put("maxId", maxId);
        }
        if (after != null) {
            sql.append(" AND ").append(column).append(" > :after");
            parameters.put("after", after);
        }
        return sql.toString();
    }

    static String orderAndLimit(String column, Map<String, Object> parameters, int limit, boolean fromOldest) {
        parameters.put("limit", limit);
        return " ORDER BY " + column + (fromOldest ? " ASC" : " DESC") + " LIMIT :limit";
    }

    static void checkLimit(int limit) {
        if (limit < 1) {
            throw new IllegalArgumentException("A page has to have room for something, but its limit is " + limit);
        }
    }
}
