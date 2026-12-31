package dev.biribiri.elysium.auth;

import dev.biribiri.elysium.moderation.WarningAction;
import org.jspecify.annotations.Nullable;

import java.util.UUID;

/**
 * Something staff do to an account and give a reason for.
 *
 * @param action   anything but {@link WarningAction#DELETE_STATUSES}, which isn't done to an account
 * @param text     what to tell the account, as plain text, or null for nothing
 * @param reportId the report it came of, which it resolves, or null
 * @param notified whether to tell the account, which can find the warning on the website either way
 */
public record StaffAction(WarningAction action, @Nullable String text, @Nullable UUID reportId, boolean notified) {

    public StaffAction {
        if (action == WarningAction.DELETE_STATUSES) {
            throw new IllegalArgumentException("Statuses are removed one at a time, not through their account");
        }
    }
}
