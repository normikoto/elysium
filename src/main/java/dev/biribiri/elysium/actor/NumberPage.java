package dev.biribiri.elysium.actor;

import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Map;

/**
 * Like {@link IdPage}, for a list whose IDs are numbers that increase as it grows, such as notifications and bookmarks,
 * which clients made for Pleroma read as integers.
 *
 * @param maxId   only those older than this, or null
 * @param sinceId only those newer than this, starting from the newest, or null
 * @param minId   only those newer than this, starting from the closest to it, or null. Takes priority over
 *                {@code sinceId}, and the page is still newest first.
 */
public record NumberPage(int limit, @Nullable Long maxId, @Nullable Long sinceId, @Nullable Long minId) {

    public NumberPage {
        PageCursors.checkLimit(limit);
    }

    /**
     * As {@link IdPage#fromOldest}.
     */
    public boolean fromOldest() {
        return minId != null;
    }

    /**
     * What the page has to be newer than, or null.
     */
    public @Nullable Long after() {
        return minId != null ? minId : sinceId;
    }

    /**
     * As {@link IdPage#cursors}, on a numbered ID column.
     */
    public String cursors(String column, Map<String, Object> parameters) {
        return PageCursors.cursors(column, parameters, maxId, after());
    }

    /**
     * As {@link IdPage#orderAndLimit}.
     */
    public String orderAndLimit(String column, Map<String, Object> parameters) {
        return PageCursors.orderAndLimit(column, parameters, limit, fromOldest());
    }

    /**
     * As {@link IdPage#newestFirst}.
     */
    public <T> List<T> newestFirst(List<T> found) {
        return fromOldest() ? found.reversed() : found;
    }
}
