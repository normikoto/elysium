package dev.biribiri.elysium.federation.inbound;

import dev.biribiri.elysium.content.AttachmentType;
import dev.biribiri.elysium.content.Focus;
import dev.biribiri.elysium.content.RemoteAttachment;
import dev.biribiri.elysium.content.RemoteEmoji;
import dev.biribiri.elysium.content.RemotePoll;
import dev.biribiri.elysium.content.RemoteQuote;
import dev.biribiri.elysium.content.RemoteTranslation;
import dev.biribiri.elysium.content.StatusService;
import dev.biribiri.elysium.text.PlainText;
import dev.biribiri.elysium.text.RemoteHtml;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * A {@code Note} from another server, read from its JSON. Nothing here has been checked, and {@code content} and
 * {@code summary} are HTML that hasn't been sanitized. Other types that make sense as a status, such as an
 * {@code Article}, are {@linkplain #CONVERTED_TYPES converted} to one.
 *
 * @param attributedTo the IDs in its {@code attributedTo}, apart from any {@code Group}s alongside an author
 * @param url          the page that shows it, or null if it doesn't give an HTTP or HTTPS one
 * @param content      its {@code content}, or the one in {@code contentMap}, or null if it has none
 * @param summary      its {@code summary}, or the one in {@code summaryMap}, or null if it has none
 * @param language     the key of {@code contentMap} that {@code content} is in, or null if it has none
 * @param inReplyTo    the ID of its {@code inReplyTo}, or null if it isn't a reply
 * @param published    its {@code published}, or null if that's missing or isn't a date
 * @param updated      its {@code updated}, when it was last edited, or null if that's missing or isn't a date
 * @param mentions     the {@code href} of each {@code Mention} in its {@code tag}, up to {@value #MAX_MENTIONS}
 * @param hashtags     the {@code name} of each {@code Hashtag} in its {@code tag}, which {@link StatusService} checks
 * @param attachments  what's in its {@code attachment} that has an HTTP or HTTPS URL, up to {@value #MAX_ATTACHMENTS}
 * @param quote        what it quotes, or null if it doesn't say
 * @param quotePolicy  its {@code interactionPolicy.canQuote}, or null if it has none
 * @param poll         its poll, if it's a {@code Question} with options, or null
 * @param name         its {@code name}, or the one in {@code nameMap}, which a vote in a poll has, or null if it has none
 * @param emojis       the {@code Emoji} in its {@code tag}, as {@link RemoteEmojis} reads them
 * @param translations its other languages in {@code contentMap}, up to {@value StatusService#MAX_TRANSLATIONS}
 */
// attachments mentions {@code attachment}, the property it comes from, which the check takes for a misspelled parameter.
@SuppressWarnings("InvalidParam")
record RemoteNote(
        URI id,
        List<String> attributedTo,
        @Nullable URI url,
        @Nullable String content,
        @Nullable String summary,
        @Nullable String language,
        boolean sensitive,
        @Nullable URI inReplyTo,
        @Nullable Instant published,
        @Nullable Instant updated,
        Addressing addressing,
        List<URI> mentions,
        List<String> hashtags,
        List<RemoteAttachment> attachments,
        @Nullable RemoteQuote quote,
        @Nullable QuotePolicy quotePolicy,
        @Nullable RemotePoll poll,
        @Nullable String name,
        List<RemoteEmoji> emojis,
        List<RemoteTranslation> translations) {

    private static final Set<String> STATUS_TYPES = Set.of("Note", "Question");

    /**
     * Mastodon's list of types it shows as a status made from their title, summary, and a link, rather than their
     * {@code content}. Their own server shows them better: an article could fill a timeline, and a video's files aren't
     * worth downloading. Clients show them as they look on Mastodon this way.
     */
    private static final Set<String> CONVERTED_TYPES = Set.of("Article", "Page", "Event", "Video", "Audio", "Image");

    /**
     * The properties that say what a note quotes, in the order Mastodon reads them. Only FEP-044f's comes with a way to ask
     * for consent, so a note with only the others is from a server that can't ask.
     */
    private static final List<String> QUOTE_PROPERTIES = List.of("quote", "_misskey_quote", "quoteUrl", "quoteUri");

    /**
     * FEP-e232's {@code rel} for a quote, under both of the spellings that Misskey's namespace has been given.
     */
    private static final Set<String> QUOTE_RELS =
            Set.of("https://misskey-hub.net/ns#_misskey_quote", "https://misskey-hub.net/ns/#_misskey_quote");

    /**
     * FEP-044f's {@code canQuote}, as its server gave it.
     *
     * @param automaticApproval the IDs whose quotes are approved automatically
     * @param manualApproval    the IDs whose quotes its author decides on
     */
    record QuotePolicy(List<String> automaticApproval, List<String> manualApproval) {
    }

    /**
     * Each mention is looked up, so a note can't make this server look up any number of them. Mastodon has no limit, but
     * a note mentioning more accounts than this would be spam.
     */
    static final int MAX_MENTIONS = 100;

    /**
     * Misskey's limit, the highest of the common servers', so that none of theirs are cut short. Mastodon shows 4.
     */
    static final int MAX_ATTACHMENTS = 16;

    private static final int MAX_DIMENSION = 100_000;

    private static final Pattern BLURHASH = Pattern.compile("[0-9A-Za-z#$%*+,\\-.:;=?@\\[\\]^_{|}~]{6,100}");

    /**
     * How far ahead of this server's clock an {@code updated} can be, which is what signatures allow.
     */
    private static final Duration CLOCK_SKEW = Duration.ofHours(1);

    private static final Instant EARLIEST_TIMESTAMP = Instant.parse("0001-01-01T00:00:00Z");
    private static final Instant LATEST_TIMESTAMP = Instant.parse("9999-12-31T23:59:59Z");

    RemoteNote {
        attributedTo = List.copyOf(attributedTo);
        mentions = List.copyOf(mentions);
        hashtags = List.copyOf(hashtags);
        attachments = List.copyOf(attachments);
        emojis = List.copyOf(emojis);
        translations = List.copyOf(translations);
    }

    /**
     * When the note was edited, going by its {@code updated}, or null if it doesn't say, or what it says can't be an edit.
     * Some servers send an {@code updated} equal to {@code published} for notes that were never edited. One in the future
     * would keep every later edit from being applied, since edits are ordered by it.
     *
     * @param published when it was published, or null if that isn't known
     */
    @Nullable Instant editedAt(@Nullable Instant published, Instant now) {
        if (updated == null || updated.isAfter(now.plus(CLOCK_SKEW))) {
            return null;
        }
        return published == null || updated.isAfter(published) ? updated : null;
    }

    /**
     * @return whether an object of this type can be stored as a status
     */
    static boolean isStatusType(String type) {
        return STATUS_TYPES.contains(type) || CONVERTED_TYPES.contains(type);
    }

    /**
     * @param node an object, embedded or fetched
     * @return the note, or empty if this isn't a type that can be stored as a status, or has no ID
     */
    static Optional<RemoteNote> read(JsonNode node) {
        if (!node.isObject()) {
            return Optional.empty();
        }
        var types = ActivityJson.types(node.path("type"));
        if (types.stream().noneMatch(RemoteNote::isStatusType)) {
            return Optional.empty();
        }
        var id = Optional.ofNullable(ActivityJson.text(node.path("id"))).flatMap(ActivityObject::parseUri);
        if (id.isEmpty()) {
            return Optional.empty();
        }
        var url = url(node.path("url"));
        var converted = types.stream().noneMatch(STATUS_TYPES::contains);
        var name = ActivityJson.naturalText(node, "name");
        var text = Text.read(node);
        return Optional.of(new RemoteNote(
                id.get(),
                authors(node.path("attributedTo")),
                url,
                converted ? convertedContent(name, text.summary(), url == null ? id.get() : url) : text.content(),
                converted ? null : text.summary(),
                text.language(),
                ActivityJson.flag(node.path("sensitive")),
                ActivityObject.uriOf(node.path("inReplyTo")).orElse(null),
                timestamp(node.path("published")),
                timestamp(node.path("updated")),
                Addressing.of(node),
                mentions(node.path("tag")),
                hashtags(node.path("tag")),
                attachments(node.path("attachment")),
                quote(node),
                quotePolicy(node.path("interactionPolicy").path("canQuote")),
                types.contains("Question") ? poll(node, Instant.now()) : null,
                // A converted object's name is its title, which mustn't make it look like a vote.
                converted ? null : name,
                RemoteEmojis.read(node.path("tag")),
                // A converted object's content is made from its title, which its other languages don't have.
                converted ? List.of() : text.translations()));
    }

    /**
     * PeerTube attributes a video to its channel as well as to the person who uploaded it, and only the person can be the
     * actor that sends it. A {@code Group} can only be told apart when it's embedded with its type, and is kept when
     * there's no one else, so that nothing is attributed to no one.
     */
    private static List<String> authors(JsonNode attributedTo) {
        if (!attributedTo.isArray()) {
            return ActivityJson.ids(attributedTo);
        }
        var others = attributedTo.valueStream()
                .filter(author -> !ActivityJson.types(author.path("type")).contains("Group"))
                .map(ActivityJson::idOf)
                .filter(author -> author != null)
                .distinct()
                .toList();
        return others.isEmpty() ? ActivityJson.ids(attributedTo) : others;
    }

    /**
     * The text Mastodon shows for a converted type: its title, its summary as plain text, and a link to it, each in its own
     * paragraph.
     */
    private static String convertedContent(@Nullable String name, @Nullable String summary, URI link) {
        var parts = new ArrayList<String>();
        if (name != null && !name.isBlank()) {
            parts.add(name.strip());
        }
        if (summary != null) {
            var text = RemoteHtml.plainText(RemoteHtml.sanitize(summary));
            if (!text.isBlank()) {
                parts.add(text);
            }
        }
        // Linked as a whole rather than found in the text, which would cut a URL short at trailing punctuation or at a
        // script that URLs in text can't contain.
        var rendered = parts.isEmpty() ? "" : PlainText.render(String.join("\n\n", parts));
        return rendered + PlainText.linkParagraph(link);
    }

    /**
     * A {@code Question}'s poll, as Mastodon sends it: each option is an object in {@code oneOf}, or in {@code anyOf} for
     * one that allows more than one choice, with a {@code name}, and its votes in {@code replies.totalItems}. Some servers
     * send {@code closed: true} rather than a date, which is read as closing now. Options with no name are left out.
     *
     * @return null if it has no options
     */
    static @Nullable RemotePoll poll(JsonNode node, Instant now) {
        var multiple = node.path("anyOf").isArray() && !node.path("anyOf").isEmpty();
        var choices = node.path(multiple ? "anyOf" : "oneOf");
        var options = new ArrayList<String>();
        var counts = new ArrayList<Integer>();
        for (var option : choices.isArray() ? choices : List.of(choices)) {
            if (!option.isObject()) {
                continue;
            }
            var name = ActivityJson.naturalText(option, "name");
            if (name == null || name.isBlank()) {
                continue;
            }
            options.add(name);
            counts.add(count(option.path("replies").path("totalItems")));
        }
        if (options.isEmpty()) {
            return null;
        }
        var closedNode = node.path("closed");
        var closed = closedNode.isBoolean() ? (closedNode.asBoolean() ? now : null) : timestamp(closedNode);
        var voters = node.path("votersCount");
        return new RemotePoll(options, counts, multiple, timestamp(node.path("endTime")), closed,
                voters.isNumber() && voters.canConvertToInt() ? voters.asInt() : null);
    }

    private static int count(JsonNode node) {
        return node.isNumber() && node.canConvertToInt() ? Math.max(node.asInt(), 0) : 0;
    }

    private static @Nullable RemoteQuote quote(JsonNode node) {
        URI quoted = null;
        for (var property : QUOTE_PROPERTIES) {
            quoted = firstId(node.path(property));
            if (quoted != null) {
                break;
            }
        }
        if (quoted == null) {
            quoted = ActivityJson.tags(node.path("tag")).stream()
                    .filter(tag -> "Link".equals(tag.type()) && tag.href() != null
                            && tag.rels().stream().anyMatch(QUOTE_RELS::contains))
                    .flatMap(tag -> ActivityObject.parseUri(tag.href()).stream())
                    .findFirst()
                    .orElse(null);
        }
        if (quoted == null || !InboundActivity.isStorableId(quoted.toString()) || !isWebPage(quoted)) {
            return null;
        }
        var authorization = firstId(node.path("quoteAuthorization"));
        return new RemoteQuote(quoted, !node.has("quote"), authorization);
    }

    /**
     * The first value of a property that can be an ID, an object with one, or an array of them, as Mastodon reads it.
     */
    private static @Nullable URI firstId(JsonNode node) {
        var first = node.isArray() ? node.path(0) : node;
        return ActivityObject.uriOf(first).orElse(null);
    }

    /**
     * An empty array is the same as none in JSON-LD, which FEP-044f points out, so a policy with neither is none.
     */
    private static @Nullable QuotePolicy quotePolicy(JsonNode canQuote) {
        if (!canQuote.isObject()) {
            return null;
        }
        var automatic = ActivityJson.ids(canQuote.path("automaticApproval"));
        var manual = ActivityJson.ids(canQuote.path("manualApproval"));
        return automatic.isEmpty() && manual.isEmpty() ? null : new QuotePolicy(automatic, manual);
    }

    /**
     * {@code attachment} can be one object or an array. Mastodon sends a {@code Document} for each, and others send
     * {@code Image}, {@code Video}, or {@code Audio}. Its {@code mediaType} is only what its server says, since the file
     * isn't read here. One without a URL that can be opened is left out.
     */
    private static List<RemoteAttachment> attachments(JsonNode node) {
        var attachments = new ArrayList<RemoteAttachment>();
        for (var candidate : node.isArray() ? node.valueStream().toList() : List.of(node)) {
            if (attachments.size() == MAX_ATTACHMENTS) {
                break;
            }
            if (!candidate.isObject()) {
                continue;
            }
            var types = ActivityJson.types(candidate.path("type"));
            if (types.stream().noneMatch(type -> Set.of("Document", "Image", "Video", "Audio").contains(type))) {
                continue;
            }
            var url = attachmentUrl(candidate.path("url"));
            if (url == null) {
                continue;
            }
            var mediaType = ActivityJson.text(candidate.path("mediaType"));
            attachments.add(new RemoteAttachment(
                    url,
                    attachmentType(mediaType, types),
                    mediaType == null || mediaType.length() > 255 ? null : mediaType,
                    ActivityJson.text(candidate.path("name")),
                    dimension(candidate.path("width")),
                    dimension(candidate.path("height")),
                    Optional.ofNullable(ActivityJson.text(candidate.path("blurhash")))
                            .filter(hash -> BLURHASH.matcher(hash).matches())
                            .orElse(null),
                    focus(candidate.path("focalPoint"))));
        }
        return attachments;
    }

    /**
     * Like a note's {@code url}, except that a {@code Link}'s {@code mediaType} is the file's, so any is taken.
     */
    private static @Nullable URI attachmentUrl(JsonNode node) {
        for (var candidate : node.isArray() ? node.valueStream().toList() : List.of(node)) {
            var href = candidate.isObject() ? ActivityJson.text(candidate.path("href")) : ActivityJson.text(candidate);
            var uri = Optional.ofNullable(href)
                    .flatMap(ActivityObject::parseUri)
                    .filter(RemoteNote::isWebPage)
                    .filter(parsed -> InboundActivity.isStorableId(parsed.toString()));
            if (uri.isPresent()) {
                return uri.get();
            }
        }
        return null;
    }

    /**
     * The {@code mediaType} decides, as on Mastodon, and the object's type only when there's none.
     */
    private static AttachmentType attachmentType(@Nullable String mediaType, List<String> types) {
        if (mediaType != null) {
            var lower = mediaType.toLowerCase(Locale.ROOT);
            if (lower.startsWith("image/")) {
                return AttachmentType.IMAGE;
            }
            if (lower.startsWith("video/")) {
                return AttachmentType.VIDEO;
            }
            if (lower.startsWith("audio/")) {
                return AttachmentType.AUDIO;
            }
            return AttachmentType.UNKNOWN;
        }
        return types.contains("Image") ? AttachmentType.IMAGE
                : types.contains("Video") ? AttachmentType.VIDEO
                : types.contains("Audio") ? AttachmentType.AUDIO
                : AttachmentType.UNKNOWN;
    }

    private static @Nullable Integer dimension(JsonNode node) {
        return node.isIntegralNumber() && node.canConvertToInt() && node.intValue() > 0 && node.intValue() <= MAX_DIMENSION
                ? node.intValue()
                : null;
    }

    private static @Nullable Focus focus(JsonNode node) {
        if (!node.isArray() || node.size() != 2 || !node.get(0).isNumber() || !node.get(1).isNumber()) {
            return null;
        }
        var x = node.get(0).doubleValue();
        var y = node.get(1).doubleValue();
        return Double.isFinite(x) && Double.isFinite(y) ? new Focus(x, y) : null;
    }

    /**
     * Only the {@code tag} array decides a note's hashtags, as on Mastodon, not links in its content.
     */
    private static List<String> hashtags(JsonNode tag) {
        return ActivityJson.tags(tag).stream()
                .filter(candidate -> "Hashtag".equals(candidate.type()) && candidate.name() != null)
                .map(ActivityJson.Tag::name)
                .toList();
    }

    private static List<URI> mentions(JsonNode tag) {
        return ActivityJson.tags(tag).stream()
                .filter(candidate -> "Mention".equals(candidate.type()) && candidate.href() != null)
                .flatMap(candidate -> ActivityObject.parseUri(candidate.href()).stream())
                .distinct()
                .limit(MAX_MENTIONS)
                .toList();
    }

    /**
     * {@code url} can be a string, a {@code Link}, or an array of them. Mastodon sends a string, and others send a
     * {@code Link} for each format, so a {@code Link} only counts if it's HTML or doesn't say what it is.
     */
    private static @Nullable URI url(JsonNode node) {
        for (var candidate : node.isArray() ? node.valueStream().toList() : List.of(node)) {
            String href;
            if (candidate.isObject()) {
                var mediaType = ActivityJson.text(candidate.path("mediaType"));
                href = mediaType == null || mediaType.equals("text/html")
                        ? ActivityJson.text(candidate.path("href"))
                        : null;
            } else {
                href = ActivityJson.text(candidate);
            }
            var uri = Optional.ofNullable(href)
                    .flatMap(ActivityObject::parseUri)
                    .filter(RemoteNote::isWebPage)
                    .filter(parsed -> InboundActivity.isStorableId(parsed.toString()));
            if (uri.isPresent()) {
                return uri.get();
            }
        }
        return null;
    }

    /**
     * Clients open this link, so anything else, such as a {@code javascript:} URL, is left out.
     */
    private static boolean isWebPage(URI uri) {
        return ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                && uri.getHost() != null;
    }

    /**
     * A note's text in each of its languages.
     *
     * @param language     the language {@code content} is in, or null if it isn't known
     * @param translations its other languages, which it only has when its own is known
     */
    private record Text(@Nullable String content, @Nullable String summary, @Nullable String language,
                        List<RemoteTranslation> translations) {

        /**
         * Mastodon sends the same text in {@code content} and under its language in {@code contentMap}, so a note's
         * language is the one whose text {@code content} is, or else the first one, as before notes could have several.
         * Without {@code content}, the text and its language come from the same entry, and one with no language
         * ({@code und}) is preferred, since clients have nothing to choose between then. A language's content warning is
         * the one in {@code summaryMap}, or else the note's own, so that it isn't lost in any language.
         */
        static Text read(JsonNode node) {
            var contents = ActivityJson.naturalTexts(node, "content");
            var summaries = ActivityJson.naturalTexts(node, "summary");
            var plain = ActivityJson.text(node.path("content"));
            var languages = contents.keySet().stream().filter(RemoteNote::isLanguage).toList();
            String content;
            String language;
            if (plain != null) {
                content = plain;
                language = languages.stream()
                        .filter(key -> plain.equals(contents.get(key)))
                        .findFirst()
                        .orElse(languages.isEmpty() ? null : languages.getFirst());
            } else if (contents.containsKey("und") || languages.isEmpty()) {
                content = ActivityJson.naturalText(node, "content");
                language = null;
            } else {
                language = languages.getFirst();
                content = contents.get(language);
            }
            var plainSummary = ActivityJson.text(node.path("summary"));
            // An empty string under the note's language says it has no content warning there, as Elysium sends when only
            // another language has one, so that language's mustn't be taken instead.
            var ownSummary = language == null ? null : node.path("summaryMap").path(language);
            var summary = plainSummary != null ? plainSummary
                    : ownSummary != null && ownSummary.isString() ? ActivityJson.text(ownSummary)
                    : ActivityJson.naturalText(node, "summary");
            if (language == null) {
                return new Text(content, summary, null, List.of());
            }
            var seen = new HashSet<String>();
            seen.add(language.toLowerCase(Locale.ROOT));
            var translations = contents.entrySet().stream()
                    .filter(entry -> isLanguage(entry.getKey()) && seen.add(entry.getKey().toLowerCase(Locale.ROOT)))
                    .limit(StatusService.MAX_TRANSLATIONS)
                    .map(entry -> new RemoteTranslation(
                            entry.getKey(), entry.getValue(), summaries.getOrDefault(entry.getKey(), summary)))
                    .toList();
            return new Text(content, summary, language, translations);
        }
    }

    private static boolean isLanguage(String key) {
        return !key.equals("und") && StatusService.isLanguageCode(key);
    }

    /**
     * @return null if it isn't a date, or is one outside the years 1 to 9999. PostgreSQL refuses some dates that Java can
     * parse, which would fail the whole transaction storing what has it, such as an actor and its profile.
     */
    static @Nullable Instant timestamp(JsonNode node) {
        var text = ActivityJson.text(node);
        if (text == null) {
            return null;
        }
        try {
            var parsed = OffsetDateTime.parse(text).toInstant();
            return parsed.isBefore(EARLIEST_TIMESTAMP) || parsed.isAfter(LATEST_TIMESTAMP) ? null : parsed;
        } catch (DateTimeParseException e) {
            return null;
        }
    }
}
