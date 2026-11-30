package dev.biribiri.elysium.api.web;

import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

import java.util.List;

/**
 * Mastodon's Announcement entity.
 */
@Schema(name = "Announcement", description = """
        Mastodon's Announcement entity. `content` renders the admin's plain text as HTML with links and hashtags. \
        `mentions` and `statuses` are always empty.

        `starts_at` and `ends_at` are either both set or both null. `published_at` is the last time an admin published it.""")
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
record AnnouncementResponse(
        String id,
        String content,
        @Nullable String startsAt,
        @Nullable String endsAt,
        boolean published,
        boolean allDay,
        @Nullable String publishedAt,
        String updatedAt,
        @Schema(description = "Whether the user has dismissed it.") boolean read,
        List<Object> mentions,
        List<Object> statuses,
        List<StatusTagResponse> tags,
        List<CustomEmojiResponse> emojis,
        List<AnnouncementReactionResponse> reactions
) {
}
