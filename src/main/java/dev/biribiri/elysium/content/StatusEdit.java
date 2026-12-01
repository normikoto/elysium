package dev.biribiri.elysium.content;

import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.UUID;

/**
 * What an author changes in one of their statuses. Its visibility and parent stay as they were, as on Mastodon.
 *
 * @param text         the source text, which replaces the old one
 * @param spoilerText  the content warning, or null or blank for none
 * @param language     a language code, or null or blank to keep the one it has, as on Mastodon
 * @param sensitive    whether it's sensitive, or null to keep what it is. A content warning always makes it sensitive
 * @param mediaIds     every attachment it's to have, in order, which can include new uploads, or null to keep the ones it
 *                     has
 * @param mediaChanges changes to the descriptions and focus of its attachments
 * @param quote          what to do to what it quotes, or null to keep that
 * @param quotePolicy    whose quotes of it are approved automatically, or null to keep that
 * @param poll           what to do to its poll, or null to keep the one it has, or that it has none
 * @param contentType    what the new text is written in, or null to keep what the status was written in
 * @param quoteOthers    what happens to everyone else's quotes of it, or null to keep that
 * @param translations   its text in other languages, which replace the ones it has, or null to keep those. Kept ones are
 *                       rendered again, as the new text is
 */
public record StatusEdit(@Nullable String text, @Nullable String spoilerText, @Nullable String language,
                         @Nullable Boolean sensitive, @Nullable List<UUID> mediaIds, List<MediaChange> mediaChanges,
                         @Nullable QuoteChange quote, @Nullable QuotePolicy quotePolicy, @Nullable PollChange poll,
                         @Nullable ContentType contentType, @Nullable OtherQuotes quoteOthers,
                         @Nullable List<NewTranslation> translations) {

    public StatusEdit {
        mediaIds = mediaIds == null ? null : List.copyOf(mediaIds);
        mediaChanges = mediaChanges == null ? List.of() : List.copyOf(mediaChanges);
        translations = translations == null ? null : List.copyOf(translations);
    }

    /**
     * An edit that keeps the status's translations.
     */
    public StatusEdit(@Nullable String text, @Nullable String spoilerText, @Nullable String language,
                      @Nullable Boolean sensitive, @Nullable List<UUID> mediaIds, List<MediaChange> mediaChanges,
                      @Nullable QuoteChange quote, @Nullable QuotePolicy quotePolicy, @Nullable PollChange poll,
                      @Nullable ContentType contentType, @Nullable OtherQuotes quoteOthers) {
        this(text, spoilerText, language, sensitive, mediaIds, mediaChanges, quote, quotePolicy, poll, contentType,
                quoteOthers, null);
    }

    /**
     * An edit that keeps how quotes of the status are approved.
     */
    public StatusEdit(@Nullable String text, @Nullable String spoilerText, @Nullable String language,
                      @Nullable Boolean sensitive, @Nullable List<UUID> mediaIds, List<MediaChange> mediaChanges,
                      @Nullable QuoteChange quote, @Nullable QuotePolicy quotePolicy, @Nullable PollChange poll,
                      @Nullable ContentType contentType) {
        this(text, spoilerText, language, sensitive, mediaIds, mediaChanges, quote, quotePolicy, poll, contentType,
                null);
    }

    /**
     * An edit that keeps what the status was written in.
     */
    public StatusEdit(@Nullable String text, @Nullable String spoilerText, @Nullable String language,
                      @Nullable Boolean sensitive, @Nullable List<UUID> mediaIds, List<MediaChange> mediaChanges,
                      @Nullable QuoteChange quote, @Nullable QuotePolicy quotePolicy, @Nullable PollChange poll) {
        this(text, spoilerText, language, sensitive, mediaIds, mediaChanges, quote, quotePolicy, poll, null);
    }

    public StatusEdit(@Nullable String text, @Nullable String spoilerText, @Nullable String language,
            @Nullable Boolean sensitive) {
        this(text, spoilerText, language, sensitive, null, List.of());
    }

    public StatusEdit(@Nullable String text, @Nullable String spoilerText, @Nullable String language,
                      @Nullable Boolean sensitive, @Nullable List<UUID> mediaIds, List<MediaChange> mediaChanges) {
        this(text, spoilerText, language, sensitive, mediaIds, mediaChanges, null, null);
    }

    /**
     * An edit that keeps the status's poll.
     */
    public StatusEdit(@Nullable String text, @Nullable String spoilerText, @Nullable String language,
                      @Nullable Boolean sensitive, @Nullable List<UUID> mediaIds, List<MediaChange> mediaChanges,
                      @Nullable QuoteChange quote, @Nullable QuotePolicy quotePolicy) {
        this(text, spoilerText, language, sensitive, mediaIds, mediaChanges, quote, quotePolicy, null);
    }
}
