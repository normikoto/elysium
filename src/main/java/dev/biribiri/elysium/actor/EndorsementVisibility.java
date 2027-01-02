package dev.biribiri.elysium.actor;

import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;

/**
 * Whether a local account shows other people the accounts it endorses.
 */
public enum EndorsementVisibility {
    /** Hidden while the account hides its followers and following. */
    SAME_AS_FOLLOWS,
    SHOW,
    HIDE;

    public String value() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static Optional<EndorsementVisibility> fromValue(String value) {
        return Arrays.stream(values()).filter(visibility -> visibility.value().equals(value)).findFirst();
    }
}
