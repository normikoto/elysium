package dev.biribiri.elysium.moderation;

import java.util.UUID;

/**
 * An account appealed a warning, so staff have to hear about it.
 */
public record AppealFiled(UUID warningId, UUID targetId) {
}
