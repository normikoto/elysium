package dev.biribiri.elysium.moderation;

import org.jspecify.annotations.Nullable;

/**
 * Allowlist mode was turned on, or an allow was removed while it's on, so what's stored from servers that aren't allowed
 * any more has to be removed.
 *
 * @param domain the domain whose allow was removed, or null when the mode was turned on
 */
public record AllowlistNarrowed(@Nullable String domain) {
}
