package dev.biribiri.elysium.moderation;

import java.util.Arrays;
import java.util.Optional;

/**
 * Why an account was reported, with the names Mastodon's API uses. Only a {@link #VIOLATION} cites the server's rules,
 * and it always cites at least one.
 */
public enum ReportCategory {
    SPAM("spam"),
    LEGAL("legal"),
    VIOLATION("violation"),
    OTHER("other");

    private final String value;

    ReportCategory(String value) {
        this.value = value;
    }

    public String value() {
        return value;
    }

    public static Optional<ReportCategory> fromValue(String value) {
        return Arrays.stream(values()).filter(category -> category.value.equals(value)).findFirst();
    }
}
