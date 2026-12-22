package dev.biribiri.elysium.api.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import dev.biribiri.elysium.content.ContentType;
import dev.biribiri.elysium.content.Status;
import dev.biribiri.elysium.text.RemoteHtml;
import dev.biribiri.elysium.content.BoostStats;
import dev.biribiri.elysium.content.LikeStats;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Mastodon's Status entity.
 *
 * @param text the source text, which is only included when a status is deleted, so that clients can offer to redraft it
 */
@Schema(name = "Status", description = """
        Mastodon's Status entity. `card` is always null, and `url` is null only for boosts. A boost contains the \
        original status in `reblog` and has no content of its own. Local followers-only and direct status URLs \
        require a website login with permission to view the status.

        When the viewer cannot see a reply's parent, `in_reply_to_id` and `in_reply_to_account_id` are null. Once a \
        followers-only or direct parent is deleted, `in_reply_to_account_id` is null on replies from other accounts. \
        `reblogs_count`, `favourites_count`, and `quotes_count` count only interactions Elysium knows about. `mentions` \
        excludes suspended or deleted accounts, and recipients of a remote status that it did not mention. `edited_at` \
        is the last edit time, or null if there was no edit.""")
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
record StatusResponse(
        String id,
        String createdAt,
        @Nullable String editedAt,
        @Nullable String inReplyToId,
        @Nullable String inReplyToAccountId,
        boolean sensitive,
        @Nullable String spoilerText,
        String visibility,
        @Schema(description = """
                Whether the status stays on this server, as on glitch-soc. Only accounts logged in here can see it. A \
                boost of one is local-only too.""")
        boolean localOnly,
        @Nullable String language,
        @Schema(description = """
                Whether `POST /api/v1/statuses/:id/translate` can give the status in another language: its author \
                wrote it in one, or it's public or unlisted and the server's translation service knows its language.""")
        boolean translatable,
        @Schema(description = """
                Not in Mastodon. The languages the status has text in besides `language`, in the order its author gave \
                them. Empty for a boost.""")
        List<String> translationLanguages,
        String uri,
        @Nullable String url,
        long repliesCount,
        long reblogsCount,
        long favouritesCount,
        String content,
        @Schema(description = "The source text, only when the status has just been deleted.")
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable String text,
        @Schema(implementation = Object.class, nullable = true, description = "The boosted status, for a boost.")
        @Nullable StatusResponse reblog,
        @Nullable Object application,
        AccountResponse account,
        List<MediaAttachmentResponse> mediaAttachments,
        List<MentionResponse> mentions,
        List<StatusTagResponse> tags,
        List<CustomEmojiResponse> emojis,
        @Nullable Object card,
        @Schema(nullable = true, description = "Its poll, or null if it has none. A boost has none of its own.")
        @Nullable PollResponse poll,
        boolean favourited,
        boolean reblogged,
        @Schema(description = "Whether the viewer muted the status's thread. Always false for a boost.")
        boolean muted,
        boolean bookmarked,
        boolean pinned,
        @Schema(implementation = Object.class, nullable = true, description = """
                What the status quotes, as a Quote, with the quoted status in `quoted_status`, or as a ShallowQuote, with \
                only its ID in `quoted_status_id`, for a status that's itself quoted. Null if it doesn't quote one.""")
        @Nullable Object quote,
        QuoteApprovalResponse quoteApproval,
        long quotesCount,
        @Schema(description = """
                The viewer's unexpired filters that the status matches, whatever their contexts, as on Mastodon. The \
                viewer's own statuses never match. Left out without a user.""")
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable List<FilterResponse.ResultResponse> filtered,
        @Schema(description = """
                Pleroma's extensions. `conversation_id` is a number that the statuses \
                in a thread share, and can change when the server learns that two threads are one. A boost has its \
                own, and a deleted status has null. `emoji_reactions` has the status's reactions in the order each \
                emoji was first used. A boost has none of its own. `quotes_count` is the same as the status's \
                `quotes_count`, which pleroma-fe reads only from here.""")
        Pleroma pleroma
) {

    @Schema(name = "PleromaStatus")
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record Pleroma(
            @Nullable Integer conversationId,
            List<ReactionResponse> emojiReactions,
            long quotesCount,
            @Schema(description = "Whether the author is on this server.")
            boolean local,
            @Schema(description = "The parent author's `acct`, or null without a visible parent.")
            @Nullable String inReplyToAccountAcct,
            @Schema(description = "The same as `muted`.")
            boolean threadMuted,
            @Schema(description = "True only for a reply whose parent the viewer can see.")
            boolean parentVisible,
            @Schema(description = "The status as plain text under `text/plain`.")
            Map<String, String> content,
            @Schema(description = "The content warning under `text/plain`.")
            Map<String, String> spoilerText,
            @Schema(description = """
                    The ID of the folder that the viewer bookmarked the status in, or null. A boost has none of its own.""")
            @Nullable String bookmarkFolder) {
    }

    /**
     * Mastodon's Quote entity.
     *
     * @param quotedStatus the quoted status, only when it can be shown
     */
    @Schema(name = "Quote")
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record QuoteResponse(String state, @Nullable StatusResponse quotedStatus) {
    }

    /**
     * Mastodon's ShallowQuote entity, for a quote inside a quote.
     */
    @Schema(name = "ShallowQuote")
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record ShallowQuoteResponse(String state, @Nullable String quotedStatusId) {
    }

    /**
     * @param currentUser what would happen to the viewer's quote of the status
     */
    @Schema(name = "QuoteApproval")
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record QuoteApprovalResponse(List<String> automatic, List<String> manual,
                                 String currentUser) {
    }

    /**
     * @param showsParent whether the viewer can see the status's parent. If not, neither the parent nor its author is
     *                    named, as when the parent isn't stored
     * @param reblog the boosted status, for a boost, or null
     * @param pinned   whether the viewer pinned it, which only its author can have
     * @param bookmarked whether the viewer bookmarked it
     * @param bookmarkFolder the ID of the folder the viewer bookmarked it in, or null
     * @param muted whether the viewer muted its thread
     * @param filtered the viewer's filters that it matches, or null if there's no viewer
     * @param conversationId a number that identifies its thread, or null if it's been deleted
     * @param translationLanguages the languages it has text in besides its own
     * @param machineTranslatable whether the server's translation service can translate it
     */
    static StatusResponse from(
            Status status, boolean showsParent, @Nullable String parentAcct, boolean local,
            AccountResponse account, List<MentionResponse> mentions,
            List<StatusTagResponse> tags, List<CustomEmojiResponse> emojis, List<MediaAttachmentResponse> mediaAttachments,
            boolean includeText, LikeStats likes, BoostStats boosts, @Nullable StatusResponse reblog, @Nullable Object quote,
            QuoteApprovalResponse quoteApproval, long quotesCount, @Nullable PollResponse poll, boolean pinned,
            boolean bookmarked, @Nullable String bookmarkFolder, boolean muted, @Nullable List<FilterResponse.ResultResponse> filtered,
            List<ReactionResponse> reactions, @Nullable Integer conversationId, List<String> translationLanguages,
            boolean machineTranslatable) {
        return new StatusResponse(
                status.id().toString(),
                ApiTimestamps.format(status.publishedAt()),
                status.editedAt() == null ? null : ApiTimestamps.format(status.editedAt()),
                showsParent ? string(status.inReplyToId()) : null,
                showsParent ? string(status.inReplyToAccountId()) : null,
                status.sensitive(),
                status.spoilerText(),
                status.visibility().value(),
                status.localOnly(),
                status.language(),
                machineTranslatable || !translationLanguages.isEmpty(),
                List.copyOf(translationLanguages),
                status.uri().toString(),
                pageUrl(status),
                status.repliesCount(),
                boosts.count(),
                likes.count(),
                status.content(),
                includeText ? status.text() : null,
                reblog,
                null,
                account,
                mediaAttachments,
                mentions,
                tags,
                emojis,
                null,
                poll,
                likes.favourited(),
                boosts.reblogged(),
                muted,
                bookmarked,
                pinned,
                quote,
                quoteApproval,
                quotesCount,
                filtered,
                new Pleroma(conversationId, reactions, quotesCount, local, parentAcct, muted,
                        showsParent && status.inReplyToId() != null,
                        Map.of("text/plain", status.contentType() == ContentType.MARKDOWN
                                ? RemoteHtml.plainText(status.content()) : status.text()),
                        Map.of("text/plain", status.spoilerText()), bookmarkFolder));
    }

    private static @Nullable String pageUrl(Status status) {
        return status.isReblog() ? null : status.link().toString();
    }

    private static @Nullable String string(@Nullable UUID id) {
        return id == null ? null : id.toString();
    }
}
