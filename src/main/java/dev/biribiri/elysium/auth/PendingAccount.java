package dev.biribiri.elysium.auth;

import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.UUID;

/**
 * A sign-up that waits for an admin to approve it. It has no actor yet, and the account it
 * becomes takes its ID.
 *
 * @param email  the address it confirmed, or null if it used an invite and gave none
 * @param reason why they want to join, or null
 */
public record PendingAccount(
        UUID id, String username, @Nullable String email, @Nullable String reason, Instant createdAt) {

    @Override
    public String toString() {
        return "PendingAccount[id=" + id + ", username=" + username + "]";
    }
}
