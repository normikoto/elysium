package dev.biribiri.elysium.moderation;

import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.UUID;

/**
 * One of this server's rules, which people agree to when they sign up.
 *
 * @param text      plain text
 * @param hint      plain text that explains it, empty for none
 * @param position  where it goes among the others, lowest first
 * @param deletedAt when an admin deleted it, or null if it's still one of the rules. A deleted rule is only kept for
 *                  the reports that cite it.
 */
public record Rule(UUID id, String text, String hint, int position, Instant createdAt, Instant updatedAt,
                   @Nullable Instant deletedAt) {

    public boolean isDeleted() {
        return deletedAt != null;
    }
}
