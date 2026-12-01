package dev.biribiri.elysium.content;

import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.UUID;

/**
 * What an author submits to create a status.
 *
 * @param spoilerText the content warning, or null for none
 * @param language    the language code, or null if not set
 * @param inReplyToId the status being replied to, or null if this isn't a reply
 * @param mediaIds    the author's uploads to attach, in order
 * @param quotedStatusId the status to quote, or null for none
 * @param quotePolicy whose quotes of this status are approved automatically, or null for the author's default
 * @param poll        its poll, or null for none
 * @param localOnly   whether it stays on this server. A reply to or quote of a local-only status is local-only whatever
 *                    this says
 * @param contentType what its text is written in
 * @param quoteOthers what happens to everyone else's quotes of it, or null for the author's default
 * @param translations its text in other languages, in the order they're to be sent in, which needs it to have a
 *                     language
 */
public record NewStatus(
        @Nullable String text,
        @Nullable String spoilerText,
        @Nullable String language,
        Visibility visibility,
        boolean sensitive,
        @Nullable UUID inReplyToId,
        List<UUID> mediaIds,
        @Nullable UUID quotedStatusId,
        @Nullable QuotePolicy quotePolicy,
        @Nullable NewPoll poll,
        boolean localOnly,
        ContentType contentType,
        @Nullable OtherQuotes quoteOthers,
        List<NewTranslation> translations
) {

    public NewStatus {
        mediaIds = mediaIds == null ? List.of() : List.copyOf(mediaIds);
        contentType = contentType == null ? ContentType.PLAIN : contentType;
        translations = translations == null ? List.of() : List.copyOf(translations);
    }

    /**
     * A status in only one language.
     */
    public NewStatus(@Nullable String text, @Nullable String spoilerText, @Nullable String language, Visibility visibility,
                     boolean sensitive, @Nullable UUID inReplyToId, List<UUID> mediaIds, @Nullable UUID quotedStatusId,
                     @Nullable QuotePolicy quotePolicy, @Nullable NewPoll poll, boolean localOnly, ContentType contentType,
                     @Nullable OtherQuotes quoteOthers) {
        this(text, spoilerText, language, visibility, sensitive, inReplyToId, mediaIds, quotedStatusId, quotePolicy, poll,
                localOnly, contentType, quoteOthers, List.of());
    }

    /**
     * A status whose quotes are approved as its author's default says.
     */
    public NewStatus(@Nullable String text, @Nullable String spoilerText, @Nullable String language, Visibility visibility,
                     boolean sensitive, @Nullable UUID inReplyToId, List<UUID> mediaIds, @Nullable UUID quotedStatusId,
                     @Nullable QuotePolicy quotePolicy, @Nullable NewPoll poll, boolean localOnly, ContentType contentType) {
        this(text, spoilerText, language, visibility, sensitive, inReplyToId, mediaIds, quotedStatusId, quotePolicy, poll,
                localOnly, contentType, null);
    }

    /**
     * A status written in plain text.
     */
    public NewStatus(@Nullable String text, @Nullable String spoilerText, @Nullable String language, Visibility visibility,
                     boolean sensitive, @Nullable UUID inReplyToId, List<UUID> mediaIds, @Nullable UUID quotedStatusId,
                     @Nullable QuotePolicy quotePolicy, @Nullable NewPoll poll, boolean localOnly) {
        this(text, spoilerText, language, visibility, sensitive, inReplyToId, mediaIds, quotedStatusId, quotePolicy, poll,
                localOnly, ContentType.PLAIN);
    }

    public NewStatus(@Nullable String text, @Nullable String spoilerText, @Nullable String language, Visibility visibility,
                     boolean sensitive, @Nullable UUID inReplyToId) {
        this(text, spoilerText, language, visibility, sensitive, inReplyToId, List.of());
    }

    public NewStatus(@Nullable String text, @Nullable String spoilerText, @Nullable String language, Visibility visibility,
                     boolean sensitive, @Nullable UUID inReplyToId, List<UUID> mediaIds) {
        this(text, spoilerText, language, visibility, sensitive, inReplyToId, mediaIds, null, null);
    }

    /**
     * A status with no poll.
     */
    public NewStatus(@Nullable String text, @Nullable String spoilerText, @Nullable String language, Visibility visibility,
                     boolean sensitive, @Nullable UUID inReplyToId, List<UUID> mediaIds, @Nullable UUID quotedStatusId,
                     @Nullable QuotePolicy quotePolicy) {
        this(text, spoilerText, language, visibility, sensitive, inReplyToId, mediaIds, quotedStatusId, quotePolicy, null);
    }

    /**
     * A status that federates.
     */
    public NewStatus(@Nullable String text, @Nullable String spoilerText, @Nullable String language, Visibility visibility,
                     boolean sensitive, @Nullable UUID inReplyToId, List<UUID> mediaIds, @Nullable UUID quotedStatusId,
                     @Nullable QuotePolicy quotePolicy, @Nullable NewPoll poll) {
        this(text, spoilerText, language, visibility, sensitive, inReplyToId, mediaIds, quotedStatusId, quotePolicy, poll,
                false);
    }
}
