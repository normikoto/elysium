package dev.biribiri.elysium.api.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

/**
 * Mastodon's Notification entity, with Pleroma's emoji reactions and {@code is_seen}.
 */
@Schema(name = "Notification", description = "An account notification.  Currently only mention, status, follow, follow_request, favourite, reblog, quote, quoted_update, update, poll, move, severed_relationships, moderation_warning, admin.report, pending.quote, and Pleroma's pleroma:emoji_reaction events are generated.")
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
record NotificationResponse(
        String id, String type, String createdAt, AccountResponse account,
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable StatusResponse status,
        String groupKey,
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable ReportResponse report,
        @Schema(description = "For `pleroma:emoji_reaction`, the emoji, named as in an EmojiReaction.")
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable String emoji,
        @Schema(description = "For `pleroma:emoji_reaction` with a custom emoji, its image.")
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable String emojiUrl,
        @Schema(description = "For `move`, the account that `account` moved to.")
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable AccountResponse target,
        @Schema(description = "For `severed_relationships`, what ended the follows, and how many.")
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable SeveranceEventResponse event,
        @Schema(description = "For `moderation_warning`, what staff did, and why.")
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable AccountWarningResponse moderationWarning,
        @Schema(description = "Pleroma's extensions, which only have `is_seen`.")
        Pleroma pleroma) {

    /**
     * @param seen whether the notification is at or before the notifications marker, or was marked as seen on its own, so it
     *             isn't counted as unread
     */
    @Schema(name = "PleromaNotification")
    record Pleroma(@JsonProperty("is_seen") boolean seen) {
    }
}
