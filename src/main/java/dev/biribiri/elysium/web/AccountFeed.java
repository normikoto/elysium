package dev.biribiri.elysium.web;

import org.jspecify.annotations.Nullable;

import java.net.URI;
import java.time.Instant;
import java.util.List;

/**
 * An account's newest posts as a feed reader gets them, apart from any one format.
 *
 * @param title       the account's display name, or its address if it has none
 * @param link        the account's profile page
 * @param self        where this feed is served
 * @param description the bio, as plain text
 * @param image       the avatar, or null if it has none
 * @param entries     newest first
 */
record AccountFeed(String title, URI link, URI self, String description, @Nullable URI image, List<Entry> entries) {

    AccountFeed {
        entries = List.copyOf(entries);
    }

    /**
     * @param updatedAt when the post was last edited, or when it was published if it never was
     * @param author    the author's display name, or their address if they have none
     * @param warning   the content warning, as plain text, or empty if there's none
     * @param html      the content, safe to show, with its content warning before it
     * @param tags      the hashtags' names, without the hash
     * @param media     the attachments, in order
     */
    record Entry(URI link, Instant publishedAt, Instant updatedAt, String author, String warning, String html,
                 List<String> tags, List<Media> media) {

        Entry {
            tags = List.copyOf(tags);
            media = List.copyOf(media);
        }
    }

    /**
     * @param type        the MIME type, or null if it isn't known
     * @param size        in bytes, or null if it isn't known
     * @param description the alt text, or null if there's none
     */
    record Media(URI url, @Nullable String type, @Nullable Long size, @Nullable String description) {
    }
}
