package dev.biribiri.elysium.content;

import org.jspecify.annotations.Nullable;

import java.util.UUID;

/**
 * A folder that a local account sorts its bookmarks into.
 *
 * @param emoji       a Unicode emoji, or this server's custom emoji as its shortcode in colons, or null for none
 * @param customEmoji the custom emoji that {@code emoji} names, or null if it isn't one
 */
public record BookmarkFolder(UUID id, String name, @Nullable String emoji, @Nullable CustomEmoji customEmoji) {
}
