package dev.biribiri.elysium.api.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import dev.biribiri.elysium.actor.InstanceProperties;
import dev.biribiri.elysium.content.ReactionSummary;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

import java.util.List;

/**
 * Pleroma's EmojiReaction entity.
 *
 * @param accounts the most recent accounts that reacted with it, only when they're listed
 */
@Schema(name = "EmojiReaction", description = """
        Pleroma's EmojiReaction entity: everyone's reactions to a status with one emoji. `name` is the Unicode emoji, or a \
        custom emoji's shortcode, followed by `@` and its server's domain for one from another server. A custom emoji has \
        `url` and `static_url`. `accounts` is only in a listing of a status's reactions.""")
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
record ReactionResponse(
        String name,
        long count,
        boolean me,
        @Nullable String url,
        @Nullable String staticUrl,
        @Nullable List<AccountResponse> accounts
) {

    static ReactionResponse of(
            ReactionSummary summary, InstanceProperties instance, @Nullable List<AccountResponse> accounts) {
        var emoji = summary.emoji();
        return new ReactionResponse(
                summary.name(),
                summary.count(),
                summary.me(),
                emoji == null ? null : emoji.url(instance).toString(),
                emoji == null ? null : emoji.staticUrl(instance).toString(),
                accounts);
    }

    /**
     * Where Pleroma's extensions to a status go.
     */
    @Schema(name = "PleromaStatus")
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record Pleroma(@Nullable Integer conversationId, List<ReactionResponse> emojiReactions, long quotesCount) {
    }
}
