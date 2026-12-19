package dev.biribiri.elysium.timeline;

import java.time.Instant;

/**
 * Where an account has read up to in one timeline, as Mastodon's markers save it.
 *
 * @param lastReadId a status's UUID for the home timeline, and a notification's number for notifications
 * @param version how many times it has been saved, which a save checks so that it doesn't overwrite a newer one
 */
public record Marker(String lastReadId, int version, Instant updatedAt) {
}
