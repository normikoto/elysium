package dev.biribiri.elysium.moderation;

import java.util.UUID;

/**
 * Staff warned a local account, and want it to be told.
 */
public record WarningIssued(UUID warningId, UUID targetId) {
}
