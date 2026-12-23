package dev.biribiri.elysium.moderation;

import java.time.Instant;
import java.util.UUID;

/**
 * An email provider that people can't sign up with, or only with an admin's approval.
 *
 * @param domain            covers its subdomains too
 * @param allowWithApproval whether sign-ups wait for an admin instead of being refused
 */
public record EmailDomainBlock(UUID id, String domain, boolean allowWithApproval, Instant createdAt) {
}
