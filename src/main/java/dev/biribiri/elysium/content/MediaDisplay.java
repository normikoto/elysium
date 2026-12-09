package dev.biribiri.elysium.content;

import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;

/**
 * Which statuses' media an account wants hidden until it's asked for, as Mastodon's {@code reading:expand:media}.
 */
public enum MediaDisplay {
    /** Only media in statuses marked sensitive. */
    DEFAULT,
    SHOW_ALL,
    HIDE_ALL;

    public String value() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static Optional<MediaDisplay> fromValue(String value) {
        return Arrays.stream(values()).filter(display -> display.value().equals(value)).findFirst();
    }

    /**
     * Whether the media of a status is hidden, given whether it's marked sensitive.
     */
    public boolean hides(boolean sensitive) {
        return switch (this) {
            case DEFAULT -> sensitive;
            case SHOW_ALL -> false;
            case HIDE_ALL -> true;
        };
    }
}
