package dev.biribiri.elysium.moderation;

import java.util.Arrays;
import java.util.Optional;

/**
 * What staff did to an account when they warned it, with the names Mastodon's API uses.
 */
public enum WarningAction {
    /** Only the warning. */
    NONE("none"),
    DISABLE("disable"),
    DELETE_STATUSES("delete_statuses"),
    SENSITIVE("sensitive"),
    SILENCE("silence"),
    SUSPEND("suspend");

    private final String value;

    WarningAction(String value) {
        this.value = value;
    }

    public String value() {
        return value;
    }

    public static Optional<WarningAction> fromValue(String value) {
        return Arrays.stream(values()).filter(action -> action.value.equals(value)).findFirst();
    }
}
