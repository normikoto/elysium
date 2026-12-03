package dev.biribiri.elysium.timeline;

import java.time.Instant;
import java.util.UUID;

/**
 * Where an account has read up to in one timeline, as Mastodon's markers save it.
 *
 * @param version how many times it has been saved, which a save checks so that it doesn't overwrite a newer one
 */
public record Marker(UUID lastReadId, int version, Instant updatedAt) {
}
