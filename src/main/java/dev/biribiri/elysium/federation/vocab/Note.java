package dev.biribiri.elysium.federation.vocab;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import dev.biribiri.elysium.actor.Actor;
import dev.biribiri.elysium.content.ContentType;
import dev.biribiri.elysium.content.Poll;
import dev.biribiri.elysium.content.Status;
import dev.biribiri.elysium.content.StatusTranslation;
import dev.biribiri.elysium.content.Visibility;
import org.jspecify.annotations.Nullable;

import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * An ActivityPub object for a status.
 *
 * @param updated    when it was last edited, or null if it never was, which tells a server that gets two {@code Update}s
 *                   which is newer
 * @param summary    the content warning as plain text, or null for none. ActivityStreams allows HTML here, but Mastodon
 *                   sends and reads this as plain text, so escaping it would show the escapes in its content warnings.
 * @param inReplyTo  the parent status, or null if this isn't a reply or the parent can't be shown
 * @param thread     the FEP-f228 collection of the posts in its thread, or null if this server doesn't serve one for it.
 *                   The Java name differs because {@code context} is the {@code @context}.
 * @param contentMap the content under its language, then under each of its other languages, or null if no language is
 *                   set
 * @param summaryMap the content warning in the same languages, or null if there's no language or no content warning in
 *                   any of them
 * @param source     the text as the author wrote it in Markdown, as Misskey and Pleroma send it, for servers that render
 *                   it themselves, or null for plain text, which says nothing {@code content} doesn't
 * @param tag        the accounts it mentions, then its hashtags, or null if it has neither
 * @param attachment its attachments, in order, or null if it has none
 * @param quote              the status it quotes, as FEP-044f has it, or null if it doesn't quote one
 * @param quoteUri           the same, for servers that read Fedibird's term, once the quote is approved
 * @param quoteUrl           the same, for servers that read Misskey's other term, once the quote is approved
 * @param misskeyQuote       the same, for servers that read Misskey's term, once the quote is approved
 * @param quoteAuthorization the quoted author's {@code QuoteAuthorization}, or null if there's none to show
 * @param interactionPolicy  who can quote it
 * @param oneOf              a poll's options when only one can be chosen, which makes this a {@code Question}
 * @param anyOf              a poll's options when any number can be chosen, which makes this a {@code Question}
 * @param endTime            when a poll's voting closes
 * @param closed             when a poll's voting closed, once it has
 * @param votersCount        how many accounts have voted in a poll, which Mastodon's term is for
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record Note(
        @JsonProperty("@context") @Nullable List<Object> context,
        URI id,
        String type,
        URI attributedTo,
        URI url,
        String published,
        @Nullable String updated,
        List<String> to,
        List<String> cc,
        String content,
        boolean sensitive,
        @Nullable String summary,
        @Nullable URI inReplyTo,
        @JsonProperty("context") @Nullable URI thread,
        @Nullable Map<String, String> contentMap,
        @Nullable Map<String, String> summaryMap,
        @Nullable Source source,
        @Nullable List<Tag> tag,
        @Nullable List<Document> attachment,
        URI likes,
        URI shares,
        @Nullable URI quote,
        @Nullable URI quoteUri,
        @Nullable URI quoteUrl,
        @JsonProperty("_misskey_quote") @Nullable URI misskeyQuote,
        @Nullable URI quoteAuthorization,
        InteractionPolicy interactionPolicy,
        @Nullable List<PollOption> oneOf,
        @Nullable List<PollOption> anyOf,
        @Nullable String endTime,
        @Nullable String closed,
        @Nullable Integer votersCount
) {

    static final Map<String, Object> TERMS = terms();

    /**
     * Adds Mastodon's terms for attachments, and the terms for quotes, which aren't in the ActivityStreams vocabulary.
     */
    public static final List<Object> CONTEXT = List.of(ActivityStreams.CONTEXT, TERMS);

    /**
     * Mastodon's terms, and those for quotes: FEP-044f's, the older ones that other servers read, and GoToSocial's for
     * interaction policies.
     */
    private static Map<String, Object> terms() {
        var terms = new LinkedHashMap<String, Object>();
        terms.put("sensitive", "as:sensitive");
        terms.put(Hashtag.CONTEXT_TERM, Hashtag.CONTEXT_IRI);
        terms.put("toot", "http://joinmastodon.org/ns#");
        terms.put("blurhash", "toot:blurhash");
        terms.put("focalPoint", Map.of("@container", "@list", "@id", "toot:focalPoint"));
        terms.put("votersCount", "toot:votersCount");
        terms.put(Emoji.CONTEXT_TERM, Emoji.CONTEXT_IRI);
        terms.put("quote", Map.of("@id", "https://w3id.org/fep/044f#quote", "@type", "@id"));
        terms.put("quoteUri", "http://fedibird.com/ns#quoteUri");
        terms.put("quoteUrl", "as:quoteUrl");
        terms.put("_misskey_quote", "https://misskey-hub.net/ns#_misskey_quote");
        terms.put("quoteAuthorization", Map.of("@id", "https://w3id.org/fep/044f#quoteAuthorization", "@type", "@id"));
        terms.put("gts", "https://gotosocial.org/ns#");
        terms.put("interactionPolicy", Map.of("@id", "gts:interactionPolicy", "@type", "@id"));
        terms.put("canQuote", Map.of("@id", "gts:canQuote", "@type", "@id"));
        terms.put("automaticApproval", Map.of("@id", "gts:automaticApproval", "@type", "@id"));
        terms.put("manualApproval", Map.of("@id", "gts:manualApproval", "@type", "@id"));
        return Collections.unmodifiableMap(terms);
    }

    /**
     * ActivityStreams' {@code source}: what {@code content} was rendered from.
     */
    public record Source(String content, String mediaType) {
    }

    /**
     * What a {@code Note} says about what it quotes.
     *
     * @param quoted        the quoted status
     * @param quotedAuthor  its author, who is addressed so that their server can see a followers-only quote
     * @param shown         whether the quote is approved, or needs no approval
     * @param authorization the {@code QuoteAuthorization} that approved it, or null if none is needed or given
     */
    public record Quote(URI quoted, @Nullable URI quotedAuthor, boolean shown, @Nullable URI authorization) {
    }

    /**
     * FEP-044f's {@code interactionPolicy}, which only says who can quote.
     */
    public record InteractionPolicy(CanQuote canQuote) {

        public static InteractionPolicy automatic(List<String> approved) {
            return new InteractionPolicy(new CanQuote(List.copyOf(approved), null));
        }

        /**
         * @param approved whose quotes are approved without the author looking at them
         * @param reviewed whose quotes the author approves by hand
         */
        public static InteractionPolicy manual(List<String> approved, List<String> reviewed) {
            return new InteractionPolicy(new CanQuote(List.copyOf(approved), List.copyOf(reviewed)));
        }
    }

    /**
     * @param manualApproval null when approval is only automatic, as Mastodon sends it then
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record CanQuote(List<String> automaticApproval, @Nullable List<String> manualApproval) {
    }

    /**
     * One of a poll's options, as Mastodon has it: an anonymous {@code Note} named after the option, whose replies are
     * its votes.
     */
    public record PollOption(String type, String name, Replies replies) {

        static PollOption of(Poll.Option option) {
            return new PollOption("Note", option.title(), new Replies("Collection", option.votesCount()));
        }
    }

    public record Replies(String type, int totalItems) {
    }

    /**
     * A direct status is only addressed to the accounts it mentions, so its parent's author has to be mentioned to get it,
     * as on Mastodon.
     *
     * @param inReplyTo    the parent status, or null if there's none to show
     * @param thread       the collection of the posts in its thread, or null if it isn't listed in one
     * @param parentAuthor who wrote the parent status, or null if there's none to show
     * @param mentions     the accounts the status mentions
     * @param hashtags     the status's hashtags
     * @param emojis       the status's custom emoji
     * @param attachments  the status's attachments, in order
     * @param quote        what it quotes, or null if it doesn't
     * @param policy       who can quote it
     * @param poll         its poll, or null if it has none
     * @param translations the status's text in its other languages, in order
     * @param now          what time it is, which decides whether the poll has closed
     */
    public static Note from(
            Status status, Actor author, @Nullable URI inReplyTo, @Nullable URI thread, @Nullable URI parentAuthor,
            List<Mention> mentions, List<Hashtag> hashtags, List<Emoji> emojis, List<Document> attachments,
            @Nullable Quote quote, InteractionPolicy policy, @Nullable Poll poll, List<StatusTranslation> translations,
            Instant now) {
        var others = new ArrayList<String>();
        mentions.forEach(mention -> others.add(mention.href().toString()));
        if (parentAuthor != null && !parentAuthor.equals(author.uri()) && status.visibility() != Visibility.DIRECT) {
            others.add(parentAuthor.toString());
        }
        if (quote != null && quote.quotedAuthor() != null && !quote.quotedAuthor().equals(author.uri())) {
            others.add(quote.quotedAuthor().toString());
        }
        var audience = Audience.of(status.visibility(), author, others);
        var shownQuote = quote != null && quote.shown() ? quote.quoted() : null;

        var options = poll == null ? null : poll.options().stream().map(PollOption::of).toList();
        var endsAt = poll == null ? null : poll.endsAt();
        var language = status.language();
        Map<String, String> contentMap = null;
        Map<String, String> summaryMap = null;
        if (language != null) {
            contentMap = new LinkedHashMap<>();
            contentMap.put(language, status.content());
            var summaries = new LinkedHashMap<String, String>();
            summaries.put(language, status.spoilerText());
            for (var translation : translations) {
                contentMap.put(translation.language(), translation.content());
                // A content warning mustn't be lost in any language, and the author may only have written it once.
                summaries.put(translation.language(),
                        translation.spoilerText().isEmpty() ? status.spoilerText() : translation.spoilerText());
            }
            if (summaries.values().stream().anyMatch(summary -> !summary.isEmpty())) {
                summaryMap = summaries;
            }
        }
        return new Note(
                CONTEXT,
                status.uri(),
                poll == null ? "Note" : "Question",
                author.uri(),
                // Browsers get the status's page from the same URL as this document.
                status.uri(),
                ActivityStreams.time(status.publishedAt()),
                ActivityStreams.timeOrNull(status.editedAt()),
                audience.to(),
                audience.cc(),
                status.content(),
                status.sensitive(),
                status.spoilerText().isEmpty() ? null : status.spoilerText(),
                inReplyTo,
                thread,
                contentMap,
                summaryMap,
                status.contentType() == ContentType.MARKDOWN ? new Source(status.text(), status.contentType().value())
                        : null,
                tags(mentions, hashtags, emojis, shownQuote),
                attachments.isEmpty() ? null : List.copyOf(attachments),
                URI.create(status.uri() + "/likes"),
                URI.create(status.uri() + "/shares"),
                quote == null ? null : quote.quoted(),
                shownQuote,
                shownQuote,
                shownQuote,
                quote != null && quote.shown() ? quote.authorization() : null,
                policy,
                poll != null && !poll.multiple() ? options : null,
                poll != null && poll.multiple() ? options : null,
                ActivityStreams.timeOrNull(endsAt),
                poll != null && poll.isExpired(now) ? ActivityStreams.timeOrNull(endsAt) : null,
                poll == null ? null : poll.votersCount());
    }

    /**
     * The collection of the posts in the thread that a local status starts, which FEP-f228 has its {@code context} name.
     */
    public static URI threadOf(Status root) {
        return URI.create(root.uri() + "/context");
    }

    private static @Nullable List<Tag> tags(
            List<Mention> mentions, List<Hashtag> hashtags, List<Emoji> emojis, @Nullable URI quoted) {
        var tags = new ArrayList<Tag>(mentions);
        tags.addAll(hashtags);
        tags.addAll(emojis);
        if (quoted != null) {
            tags.add(QuoteLink.of(quoted));
        }
        return tags.isEmpty() ? null : List.copyOf(tags);
    }

    /**
     * @return this object as part of an activity, which has the {@code @context} for both
     */
    public Note withoutContext() {
        return new Note(
                null, id, type, attributedTo, url, published, updated, to, cc, content, sensitive, summary, inReplyTo,
                thread, contentMap, summaryMap, source, tag, attachment, likes, shares, quote, quoteUri, quoteUrl, misskeyQuote, quoteAuthorization,
                interactionPolicy, oneOf, anyOf, endTime, closed, votersCount);
    }

    /**
     * @param updated when it last changed, for an {@code Update} sent for something other than an edit
     */
    public Note withUpdated(Instant updated) {
        return new Note(
                context, id, type, attributedTo, url, published, ActivityStreams.time(updated), to, cc, content, sensitive,
                summary, inReplyTo, thread, contentMap, summaryMap, source, tag, attachment, likes, shares, quote, quoteUri, quoteUrl, misskeyQuote,
                quoteAuthorization, interactionPolicy, oneOf, anyOf, endTime, closed, votersCount);
    }
}
