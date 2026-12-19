package dev.biribiri.elysium.timeline;

import dev.biribiri.elysium.timeline.internal.MarkerRepository;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Where each account has read up to in its timelines, for clients that keep their place across devices.
 */
@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class Markers {
    private static final String NOTIFICATIONS = "notifications";
    private final MarkerRepository markers;

    Markers(MarkerRepository markers) {
        this.markers = markers;
    }

    public Map<String, Marker> find(UUID owner, List<String> timelines) {
        return markers.find(owner, timelines);
    }

    /**
     * @param positions by timeline, each as {@link Marker#lastReadId} says, which the caller checks
     * @throws MarkerConflictException if another request changed one of these markers first
     */
    @Transactional
    public Map<String, Marker> save(UUID owner, Map<String, String> positions) {
        return markers.save(owner, positions);
    }

    /**
     * Moves the notifications marker forward to a notification, and never back, for APIs that only ever mark more as
     * read.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Advance advanceNotifications(UUID owner, long position) {
        return markers.advance(owner, NOTIFICATIONS, position);
    }

    /**
     * @param from where the marker was before it moved, or null if it didn't move or there wasn't one
     */
    public record Advance(boolean moved, @Nullable Long from) {
    }

    @Transactional
    public void removeForActor(UUID owner) {
        markers.removeForOwner(owner);
    }

    /**
     * The newest notification the account has read, if it has said.
     */
    public Optional<Long> notificationsRead(UUID owner) {
        return Optional.ofNullable(markers.find(owner, List.of(NOTIFICATIONS)).get(NOTIFICATIONS))
                .map(marker -> Long.parseLong(marker.lastReadId()));
    }
}
