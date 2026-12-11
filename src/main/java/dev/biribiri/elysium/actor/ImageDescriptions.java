package dev.biribiri.elysium.actor;

import org.jspecify.annotations.Nullable;

/**
 * What a profile's images show, for people who can't see them. Each is plain text, or null if there's none.
 */
public record ImageDescriptions(@Nullable String avatar, @Nullable String header, @Nullable String background) {

    public static final ImageDescriptions NONE = new ImageDescriptions(null, null, null);

    /**
     * The most a description can have, in code points, as for a media attachment's.
     */
    public static final int MAX_LENGTH = 1500;

    public @Nullable String of(ProfileImage.Slot slot) {
        return switch (slot) {
            case AVATAR -> avatar;
            case HEADER -> header;
            case BACKGROUND -> background;
        };
    }

    /**
     * Cleans one from another server rather than refusing it, since what it says can't be changed here: it's stripped, NUL
     * characters and lone surrogates are dropped, and it's cut to {@link #MAX_LENGTH}.
     *
     * @return null if nothing is left
     */
    public static @Nullable String remote(@Nullable String value) {
        if (value == null) {
            return null;
        }
        var cleaned = new StringBuilder();
        value.codePoints()
                .filter(codePoint -> codePoint != 0
                        && !(codePoint >= Character.MIN_SURROGATE && codePoint <= Character.MAX_SURROGATE))
                .forEach(cleaned::appendCodePoint);
        var stripped = cleaned.toString().strip();
        if (stripped.codePointCount(0, stripped.length()) > MAX_LENGTH) {
            stripped = stripped.substring(0, stripped.offsetByCodePoints(0, MAX_LENGTH)).stripTrailing();
        }
        return stripped.isEmpty() ? null : stripped;
    }
}
