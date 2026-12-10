package dev.biribiri.elysium.moderation;

import java.time.Instant;
import java.util.UUID;

/**
 * A server that this one federates with while allowlist mode is on, along with its subdomains.
 *
 * @param domain the domain, in the form {@link DomainName#parse} gives
 */
public record DomainAllow(UUID id, String domain, Instant createdAt) {
}
