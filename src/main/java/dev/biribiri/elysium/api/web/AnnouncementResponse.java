package dev.biribiri.elysium.api.web;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * Mastodon's Announcement entity.
 */
@Schema(name = "Announcement", description = """
        Mastodon's Announcement entity. `content` renders the admin's plain text as HTML with links and hashtags. \
        `mentions` and `statuses` are always empty.

        `starts_at` and `ends_at` are either both set or both null. `published_at` is the last time an admin published it.""")
record AnnouncementResponse(
        String id,
        String content,
        @JsonProperty("starts_at") @Nullable String startsAt,
        @JsonProperty("ends_at") @Nullable String endsAt,
        boolean published,
        @JsonProperty("all_day") boolean allDay,
        @JsonProperty("published_at") @Nullable String publishedAt,
        @JsonProperty("updated_at") String updatedAt,
        @Schema(description = "Whether the user has dismissed it.") boolean read,
        List<Object> mentions,
        List<Object> statuses,
        List<StatusTagResponse> tags,
        List<CustomEmojiResponse> emojis,
        List<AnnouncementReactionResponse> reactions
) {
}
