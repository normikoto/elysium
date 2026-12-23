package dev.biribiri.elysium.moderation;

import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.UUID;

/**
 * An email address that can't be used, along with its variants.
 *
 * @param emailHash what {@link CanonicalEmail} makes of the address
 * @param accountId the suspended account that the address is from, or null if an admin added the block
 */
public record CanonicalEmailBlock(UUID id, String emailHash, @Nullable UUID accountId, Instant createdAt) {
}
