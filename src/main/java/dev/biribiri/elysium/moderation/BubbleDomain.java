package dev.biribiri.elysium.moderation;

import java.time.Instant;
import java.util.UUID;

/**
 * A server in this one's bubble. Its subdomains aren't included.
 *
 * @param domain the domain, in the form {@link DomainName#parse} gives
 */
public record BubbleDomain(UUID id, String domain, Instant createdAt) {
}
