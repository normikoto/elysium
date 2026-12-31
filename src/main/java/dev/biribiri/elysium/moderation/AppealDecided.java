package dev.biribiri.elysium.moderation;

import java.util.UUID;

/**
 * Staff approved or rejected an account's appeal of a warning, so the account has to hear about it.
 */
public record AppealDecided(UUID warningId, UUID targetId) {
}
