package dev.biribiri.elysium.api.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import dev.biribiri.elysium.content.Status;
import dev.biribiri.elysium.content.BoostStats;
import dev.biribiri.elysium.content.LikeStats;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

import java.util.List;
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
record StatusResponse(
        String id,
        @JsonProperty("created_at") String createdAt,
        @JsonProperty("edited_at") @Nullable String editedAt,
        @JsonProperty("in_reply_to_id") @Nullable String inReplyToId,
        @JsonProperty("in_reply_to_account_id") @Nullable String inReplyToAccountId,
        boolean sensitive,
        @JsonProperty("spoiler_text") @Nullable String spoilerText,
        String visibility,
        @Schema(description = """
                Whether the status stays on this server, as on glitch-soc. Only accounts logged in here can see it. A \
                boost of one is local-only too.""")
        @JsonProperty("local_only") boolean localOnly,
        @Nullable String language,
        String uri,
        @Nullable String url,
        @JsonProperty("replies_count") long repliesCount,
        @JsonProperty("reblogs_count") long reblogsCount,
        @JsonProperty("favourites_count") long favouritesCount,
        String content,
        @Schema(description = "The source text, only when the status has just been deleted.")
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable String text,
        @Schema(implementation = Object.class, nullable = true, description = "The boosted status, for a boost.")
        @Nullable StatusResponse reblog,
        @Nullable Object application,
        AccountResponse account,
        @JsonProperty("media_attachments") List<MediaAttachmentResponse> mediaAttachments,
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
        @JsonProperty("quote_approval") QuoteApprovalResponse quoteApproval,
        @JsonProperty("quotes_count") long quotesCount,
        @Schema(description = """
                The viewer's unexpired filters that the status matches, whatever their contexts, as on Mastodon. The \
                viewer's own statuses never match. Left out without a user.""")
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable List<FilterResponse.ResultResponse> filtered,
        @Schema(description = """
                Pleroma's extensions, which only have `emoji_reactions`, the status's reactions in the order each emoji \
                was first used. A boost has none of its own.""")
        ReactionResponse.Pleroma pleroma
) {

    /**
     * Mastodon's Quote entity.
     *
     * @param quotedStatus the quoted status, only when it can be shown
     */
    @Schema(name = "Quote")
    record QuoteResponse(String state, @JsonProperty("quoted_status") @Nullable StatusResponse quotedStatus) {
    }

    /**
     * Mastodon's ShallowQuote entity, for a quote inside a quote.
     */
    @Schema(name = "ShallowQuote")
    record ShallowQuoteResponse(String state, @JsonProperty("quoted_status_id") @Nullable String quotedStatusId) {
    }

    /**
     * @param currentUser what would happen to the viewer's quote of the status
     */
    @Schema(name = "QuoteApproval")
    record QuoteApprovalResponse(List<String> automatic, List<String> manual,
                                 @JsonProperty("current_user") String currentUser) {
    }

    /**
     * @param showsParent whether the viewer can see the status's parent. If not, neither the parent nor its author is
     *                    named, as when the parent isn't stored
     * @param reblog the boosted status, for a boost, or null
     * @param pinned   whether the viewer pinned it, which only its author can have
     * @param bookmarked whether the viewer bookmarked it
     * @param muted whether the viewer muted its thread
     * @param filtered the viewer's filters that it matches, or null if there's no viewer
     */
    static StatusResponse from(
            Status status, boolean showsParent, AccountResponse account, List<MentionResponse> mentions,
            List<StatusTagResponse> tags, List<CustomEmojiResponse> emojis, List<MediaAttachmentResponse> mediaAttachments,
            boolean includeText, LikeStats likes, BoostStats boosts, @Nullable StatusResponse reblog, @Nullable Object quote,
            QuoteApprovalResponse quoteApproval, long quotesCount, @Nullable PollResponse poll, boolean pinned,
            boolean bookmarked, boolean muted, @Nullable List<FilterResponse.ResultResponse> filtered,
            List<ReactionResponse> reactions) {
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
                new ReactionResponse.Pleroma(reactions));
    }

    private static @Nullable String pageUrl(Status status) {
        return status.isReblog() ? null : status.link().toString();
    }

    private static @Nullable String string(@Nullable UUID id) {
        return id == null ? null : id.toString();
    }
}
