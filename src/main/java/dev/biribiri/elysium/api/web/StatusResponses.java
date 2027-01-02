package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.actor.Actor;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.actor.IdPage;
import dev.biribiri.elysium.actor.InstanceProperties;
import dev.biribiri.elysium.content.BookmarkService;
import dev.biribiri.elysium.content.BoostService;
import dev.biribiri.elysium.content.BoostStats;
import dev.biribiri.elysium.content.CustomEmoji;
import dev.biribiri.elysium.content.CustomEmojis;
import dev.biribiri.elysium.content.LikeService;
import dev.biribiri.elysium.content.LikeStats;
import dev.biribiri.elysium.content.MediaAttachment;
import dev.biribiri.elysium.content.MediaAttachments;
import dev.biribiri.elysium.content.Poll;
import dev.biribiri.elysium.content.PollService;
import dev.biribiri.elysium.content.PostFilter;
import dev.biribiri.elysium.content.PostFilterMatch;
import dev.biribiri.elysium.content.PostFilterMatcher;
import dev.biribiri.elysium.content.PostFilters;
import dev.biribiri.elysium.content.QuoteApproval;
import dev.biribiri.elysium.content.QuoteDecision;
import dev.biribiri.elysium.content.QuoteService;
import dev.biribiri.elysium.content.QuoteState;
import dev.biribiri.elysium.content.ReactionService;
import dev.biribiri.elysium.content.Status;
import dev.biribiri.elysium.content.StatusPinService;
import dev.biribiri.elysium.content.StatusPreview;
import dev.biribiri.elysium.content.StatusQuote;
import dev.biribiri.elysium.content.StatusService;
import dev.biribiri.elysium.content.StatusVersion;
import dev.biribiri.elysium.content.ThreadMuteService;
import dev.biribiri.elysium.graph.BlockService;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import java.util.zip.CRC32;

/**
 * Builds status responses, loading the accounts they embed together rather than one query per status.
 */
@Component
class StatusResponses {

    private final ActorService actors;
    private final AccountResponses accounts;
    private final InstanceProperties instance;
    private final StatusService statuses;
    private final LikeService likes;
    private final BoostService boosts;
    private final MediaAttachments attachments;
    private final QuoteService quotes;
    private final BlockService blocks;
    private final PollService polls;
    private final StatusPinService pins;
    private final PostFilters filters;
    private final CustomEmojis emojis;
    private final ReactionService reactions;
    private final BookmarkService bookmarks;
    private final ThreadMuteService threadMutes;
    private final StatusTranslator translator;

    StatusResponses(
            ActorService actors, AccountResponses accounts, InstanceProperties instance,
            StatusService statuses, LikeService likes, BoostService boosts, MediaAttachments attachments,
            QuoteService quotes, BlockService blocks, PollService polls, StatusPinService pins, PostFilters filters,
            CustomEmojis emojis, ReactionService reactions, BookmarkService bookmarks, ThreadMuteService threadMutes,
            StatusTranslator translator) {
        this.translator = translator;
        this.threadMutes = threadMutes;
        this.reactions = reactions;
        this.bookmarks = bookmarks;
        this.filters = filters;
        this.emojis = emojis;
        this.polls = polls;
        this.pins = pins;
        this.quotes = quotes;
        this.blocks = blocks;
        this.attachments = attachments;
        this.likes = likes;
        this.boosts = boosts;
        this.actors = actors;
        this.statuses = statuses;
        this.accounts = accounts;
        this.instance = instance;
    }

    /**
     * @throws RecordNotFoundException if the status's author can't be loaded
     */
    StatusResponse one(Status status, Optional<UUID> viewer) {
        return only(build(List.of(status), false, viewer, Unstored.NONE));
    }

    /**
     * @return empty if the status's author can't be loaded
     */
    Optional<StreamPayloads.StreamedStatus> streamed(Status status, Optional<UUID> viewer) {
        return build(List.of(status), false, viewer, Unstored.NONE).stream().findFirst()
                .map(built -> new StreamPayloads.StreamedStatus(built.response(), Arrays.stream(PostFilter.Context.values())
                        .filter(built::hiddenIn).collect(Collectors.toUnmodifiableSet())));
    }

    /**
     * @throws RecordNotFoundException if the status's author can't be loaded
     */
    StatusResponse oneWithText(Status status, Optional<UUID> viewer) {
        return only(build(List.of(status), true, viewer, Unstored.NONE));
    }

    /**
     * For a status that's just been deleted, whose attachments can't be found by it any more.
     *
     * @param media its attachments, from before it was deleted
     */
    StatusResponse deleted(Status status, Optional<UUID> viewer, List<MediaAttachment> media) {
        return only(build(List.of(status), true, viewer, Unstored.media(status.id(), media)));
    }

    StatusResponse preview(StatusPreview preview, Optional<UUID> viewer) {
        return only(build(List.of(preview.status()), false, viewer, Unstored.of(preview)));
    }

    /**
     * @return a status's attachments, for {@link #deleted}
     */
    List<MediaAttachment> attachmentsOf(UUID statusId) {
        return attachments.findByStatuses(List.of(statusId)).getOrDefault(statusId, List.of());
    }

    /**
     * Leaves out statuses whose author can't be loaded, like {@link #page}.
     *
     * @param context where the statuses are listed, which leaves out those the viewer's filters hide there, or empty to
     *                leave none out for that
     */
    List<StatusResponse> list(List<Status> found, Optional<UUID> viewer, Optional<PostFilter.Context> context) {
        return shown(build(found, false, viewer, Unstored.NONE), context);
    }

    /**
     * @param versions ending with the one the status has now
     * @throws RecordNotFoundException if the status's author can't be loaded
     */
    List<StatusEditResponse> history(Status status, List<StatusVersion> versions, Optional<UUID> viewer) {
        var account = actors.findById(status.actorId())
                .filter(Actor::isActive)
                .map(accounts::one)
                .orElseThrow(RecordNotFoundException::new);
        var media = attachments.findByStatuses(List.of(status.id())).getOrDefault(status.id(), List.of()).stream()
                .map(attachment -> MediaAttachmentResponse.from(attachment, instance))
                .toList();
        var emojiById = emojis.findAll(versions.stream().flatMap(version -> version.emojiIds().stream()).distinct().toList())
                .stream().collect(Collectors.toMap(CustomEmoji::id, emoji -> CustomEmojiResponse.of(emoji, instance)));
        var last = versions.size() - 1;
        var quotedNow = versions.getLast().quotedUri();
        var quoteNow = quotedNow != null && one(status, viewer).quote() instanceof StatusResponse.QuoteResponse quote
                ? quote : REPLACED_QUOTE;
        return IntStream.range(0, versions.size())
                .mapToObj(i -> StatusEditResponse.from(versions.get(i), account, i == last ? media : List.of(),
                        versions.get(i).emojiIds().stream().map(emojiById::get).filter(Objects::nonNull).toList(),
                        quoteOf(versions.get(i), quotedNow, quoteNow)))
                .toList();
    }

    /**
     * For a version whose quote has been replaced or removed since. Its approval went with it, so its quoted author could
     * no longer withdraw it, and the quoted status can't be shown. Mastodon calls that pending too.
     */
    private static final StatusResponse.QuoteResponse REPLACED_QUOTE = new StatusResponse.QuoteResponse("pending", null);

    private static StatusResponse.@Nullable QuoteResponse quoteOf(
            StatusVersion version, @Nullable URI quotedNow, StatusResponse.QuoteResponse quoteNow) {
        if (version.quotedUri() == null) {
            return null;
        }
        return version.quotedUri().equals(quotedNow) ? quoteNow : REPLACED_QUOTE;
    }

    private static StatusResponse only(List<Built> built) {
        return built.stream().findFirst().map(Built::response).orElseThrow(RecordNotFoundException::new);
    }

    private static List<StatusResponse> shown(List<Built> built, Optional<PostFilter.Context> context) {
        return built.stream().filter(status -> context.filter(status::hiddenIn).isEmpty()).map(Built::response).toList();
    }

    /**
     * @param matches the viewer's filters that the status matches, which for a boost are the boosted status's
     */
    private record Built(StatusResponse response, List<PostFilterMatch> matches) {

        boolean hiddenIn(PostFilter.Context context) {
            return matches.stream().anyMatch(match -> match.hidesIn(context));
        }
    }

    /**
     * What's known about statuses that can't be found by their IDs, because they're deleted or were never stored. Each is
     * keyed by status.
     */
    private record Unstored(
            Map<UUID, List<MediaAttachment>> media, Map<UUID, List<Actor>> mentions, Map<UUID, List<String>> tags,
            Map<UUID, List<CustomEmoji>> emojis, Map<UUID, List<String>> translationLanguages, Map<UUID, Poll> polls,
            Map<UUID, StatusQuote> quotes) {

        static final Unstored NONE = media(Map.of());

        static Unstored media(UUID statusId, List<MediaAttachment> media) {
            return media(Map.of(statusId, media));
        }

        private static Unstored media(Map<UUID, List<MediaAttachment>> media) {
            return new Unstored(media, Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of());
        }

        static Unstored of(StatusPreview preview) {
            var id = preview.status().id();
            return new Unstored(Map.of(id, preview.media()), Map.of(id, preview.mentions()), Map.of(id, preview.tags()),
                    Map.of(id, preview.emojis()), Map.of(id, preview.translationLanguages()),
                    preview.poll() == null ? Map.of() : Map.of(id, preview.poll()),
                    preview.quote() == null ? Map.of() : Map.of(id, preview.quote()));
        }
    }

    /**
     * Builds a page of statuses, with a {@code Link} header pointing to the pages around it. The links come from every
     * status found, so paging still works if {@link #build} leaves some out.
     *
     * @param parameters the request's parameters to repeat in those links, leaving out the page cursors
     * @param context    as for {@link #list}
     */
    ResponseEntity<List<StatusResponse>> page(
            String path, Map<String, ?> parameters, IdPage page, List<Status> found, Optional<UUID> viewer,
            Optional<PostFilter.Context> context) {
        var response = ResponseEntity.ok();
        PageLinks.addTo(response, instance, path, parameters, page.limit(), found.stream().map(Status::id).toList());
        return response.body(shown(build(found, false, viewer, Unstored.NONE), context));
    }

    /**
     * Like {@link #page}, for a list paged by something other than its statuses' IDs.
     *
     * @param cursors the IDs that the page's links are made from, newest first, including any whose statuses were left out
     */
    ResponseEntity<List<StatusResponse>> page(
            String path, Map<String, ?> parameters, int limit, List<?> cursors, List<Status> found,
            Optional<UUID> viewer) {
        var response = ResponseEntity.ok();
        PageLinks.addTo(response, instance, path, parameters, limit, cursors);
        return response.body(shown(build(found, false, viewer, Unstored.NONE), Optional.empty()));
    }

    /**
     * Leaves out statuses whose author can't be loaded, such as when the account was suspended or deleted after the
     * statuses were read, so that one of them doesn't fail the whole response. A boost is left out the same way when the
     * status it boosts can't be shown to the viewer.
     *
     * @param unstored used over what's found for the same statuses
     */
    private List<Built> build(
            List<Status> found, boolean includeText, Optional<UUID> viewer, Unstored unstored) {
        var originalIds = found.stream().filter(Status::isReblog).map(Status::reblogOfId).distinct().toList();
        var originals = visible(originalIds, viewer).stream()
                .collect(Collectors.toMap(Status::id, Function.identity()));
        var shown = Stream.concat(found.stream(), originals.values().stream()).filter(status -> !status.isReblog())
                .map(Status::id).distinct().toList();
        var quoteRows = new HashMap<>(quotes.findAll(shown));
        quoteRows.putAll(unstored.quotes());
        var quotedIds = quoteRows.values().stream().map(StatusQuote::quotedStatusId).filter(Objects::nonNull)
                .distinct().toList();
        var quoted = visible(quotedIds, viewer).stream().collect(Collectors.toMap(Status::id, Function.identity()));
        quoteRows.putAll(quotes.findAll(quoted.keySet()));
        var all = Stream.of(found.stream(), originals.values().stream(), quoted.values().stream()).flatMap(Function.identity())
                .toList();

        var shownParents = shownParents(all, viewer);
        var authorIds = all.stream().map(Status::actorId).collect(Collectors.toSet());
        var actorIds = Stream.concat(authorIds.stream(), shownParents.values().stream().map(Status::actorId))
                .collect(Collectors.toSet());
        var authors = actors.findByIds(actorIds).stream()
                .filter(Actor::isActive)
                .collect(Collectors.toMap(Actor::id, Function.identity()));
        var accountResponses = accounts.byId(authorIds.stream().map(authors::get).filter(Objects::nonNull).toList());
        var ids = all.stream().map(Status::id).distinct().toList();
        var mentions = new HashMap<>(statuses.findMentions(ids));
        mentions.putAll(unstored.mentions());
        var tags = new HashMap<>(statuses.findTags(ids));
        tags.putAll(unstored.tags());
        var translationLanguages = new HashMap<>(statuses.findTranslatedLanguages(ids));
        translationLanguages.putAll(unstored.translationLanguages());
        var emojisById = new HashMap<UUID, List<CustomEmojiResponse>>();
        var usedEmojis = new HashMap<>(emojis.findForStatuses(ids));
        usedEmojis.putAll(unstored.emojis());
        usedEmojis.forEach((id, used) -> emojisById.put(id, CustomEmojiResponse.of(used, instance)));
        var media = new HashMap<>(attachments.findByStatuses(ids));
        media.putAll(unstored.media());
        var likeStats = likes.stats(ids, viewer);
        var reactionsById = reactions.summaries(ids, viewer);
        var boostStats = boosts.stats(ids, viewer);
        var quoteCounts = quotes.acceptedCounts(ids);
        var pollsById = new HashMap<>(polls.findAll(ids, viewer));
        pollsById.putAll(unstored.polls());
        var pinned = pins.pinnedIds(all, viewer);
        var bookmarked = bookmarks.foldersByBookmarked(ids, viewer);
        var muted = threadMutes.mutedIds(ids, viewer);
        var threadIds = statuses.findThreadIds(ids);
        var matcher = viewer.map(filters::matcher).orElse(PostFilterMatcher.NONE);
        var byId = all.stream().collect(Collectors.toMap(Status::id, Function.identity(), (a, b) -> a));
        var matches = new HashMap<UUID, List<PostFilterMatch>>();
        // A boost has no text of its own, so its keywords are matched in what it boosts, as on Mastodon. The viewer's own
        // statuses are never filtered, as Mastodon's clients don't filter them, since hiding them here couldn't be undone.
        Function<Status, List<PostFilterMatch>> matchesOf = status -> matcher.isEmpty() ? List.of()
                : matches.computeIfAbsent(status.id(), id -> {
                    var proper = status.isReblog() ? byId.get(status.reblogOfId()) : status;
                    if (proper != null && viewer.filter(proper.actorId()::equals).isPresent()) return List.of();
                    var text = proper == null ? null : PostFilterMatcher.searchableText(
                            proper, pollsById.get(proper.id()), media.getOrDefault(proper.id(), List.of()));
                    return matcher.match(status, text);
                });
        var now = Instant.now();
        var localAuthors = authors.values().stream().filter(actors::isLocal).map(Actor::id).collect(Collectors.toSet());
        var decisions = quotes.decide(all.stream().filter(status -> !status.isReblog()).distinct().toList(), localAuthors, viewer);
        Map<UUID, BlockService.Hiding> hiding = viewer.isEmpty() ? Map.of() : blocks.hidingReasons(viewer.get(),
                quoted.values().stream().map(Status::actorId).collect(Collectors.toSet()));
        Function<Status, StatusResponse.QuoteApprovalResponse> approval = status -> approval(
                status, status.quoteApproval(), localAuthors.contains(status.actorId()), decisions.get(status.id()));
        StatusBuilder basic = (status, reblog, quote) -> StatusResponse.from(
                status,
                status.inReplyToId() == null || shownParents.containsKey(status.inReplyToId()),
                Optional.ofNullable(status.inReplyToId()).map(shownParents::get).map(Status::actorId).map(authors::get)
                        .map(actor -> actors.isLocal(actor) ? actor.username() : actor.address()).orElse(null),
                localAuthors.contains(status.actorId()),
                Objects.requireNonNull(accountResponses.get(status.actorId()), "Only statuses by active authors are built"),
                mentions.getOrDefault(status.id(), List.of()).stream()
                        .map(actor -> MentionResponse.from(actor, actors.isLocal(actor)))
                        .toList(),
                tags.getOrDefault(status.id(), List.of()).stream()
                        .map(name -> StatusTagResponse.of(name, instance))
                        .toList(),
                emojisById.getOrDefault(status.id(), List.of()),
                media.getOrDefault(status.id(), List.of()).stream()
                        .map(attachment -> MediaAttachmentResponse.from(attachment, instance))
                        .toList(),
                includeText,
                status.isReblog() ? LikeStats.EMPTY : likeStats.getOrDefault(status.id(), LikeStats.EMPTY),
                status.isReblog() ? BoostStats.EMPTY : boostStats.getOrDefault(status.id(), BoostStats.EMPTY),
                reblog,
                quote,
                approval.apply(status),
                status.isReblog() ? 0 : quoteCounts.getOrDefault(status.id(), 0L),
                Optional.ofNullable(pollsById.get(status.id()))
                        .map(poll -> PollResponse.from(poll, now, emojisById.getOrDefault(status.id(), List.of())))
                        .orElse(null),
                pinned.contains(status.id()),
                !status.isReblog() && bookmarked.containsKey(status.id()),
                status.isReblog() ? null : bookmarked.getOrDefault(status.id(), Optional.empty())
                        .map(UUID::toString).orElse(null),
                !status.isReblog() && muted.contains(status.id()),
                viewer.isEmpty() ? null
                        : matchesOf.apply(status).stream().map(FilterResponse.ResultResponse::from).toList(),
                status.isReblog() ? List.of() : reactionsById.getOrDefault(status.id(), List.of()).stream()
                        .map(summary -> ReactionResponse.of(summary, instance, null))
                        .toList(),
                // A boost keeps its own, since pleroma-fe would show it as another post in the boosted status's thread.
                conversationId(threadIds.get(status.id())),
                translationLanguages.getOrDefault(status.id(), List.of()),
                translator.canTranslate(status, pollsById.get(status.id()), media.getOrDefault(status.id(), List.of())));
        // A status that's quoted only shows what it quotes in turn by ID, as on Mastodon, so that quotes don't nest.
        Function<Status, StatusResponse> nested = status -> basic.apply(status, null,
                Optional.ofNullable(quoteRows.get(status.id())).map(StatusResponses::shallow).orElse(null));
        Function<Status, StatusResponse> full = status -> basic.apply(status, null,
                Optional.ofNullable(quoteRows.get(status.id())).map(row -> {
                    var target = Optional.ofNullable(row.quotedStatusId()).map(quoted::get)
                            .filter(candidate -> authors.containsKey(candidate.actorId()));
                    var state = state(row, target.isPresent(), target.map(Status::actorId).map(hiding::get));
                    return new StatusResponse.QuoteResponse(state,
                            SHOWS_QUOTED.contains(state) ? target.map(nested).orElse(null) : null);
                }).orElse(null));
        return found.stream()
                .filter(status -> authors.containsKey(status.actorId()))
                .flatMap(status -> {
                    if (!status.isReblog()) {
                        return Stream.of(new Built(full.apply(status), matchesOf.apply(status)));
                    }
                    var original = originals.get(status.reblogOfId());
                    if (original == null || !authors.containsKey(original.actorId())) {
                        return Stream.empty();
                    }
                    return Stream.of(new Built(basic.apply(status, full.apply(original), null), matchesOf.apply(status)));
                })
                .toList();
    }

    @FunctionalInterface
    private interface StatusBuilder {
        StatusResponse apply(Status status, @Nullable StatusResponse reblog, @Nullable Object quote);
    }

    /**
     * The parents the viewer can see. A public reply can have a parent the viewer can't, such as its author's own
     * followers-only status. Naming it would tell them that it exists, and for a local one its URI too, which is built
     * from its ID, though its {@code Note} leaves the parent out.
     */
    private Map<UUID, Status> shownParents(List<Status> all, Optional<UUID> viewer) {
        var parentIds = all.stream().map(Status::inReplyToId).filter(Objects::nonNull).distinct().toList();
        if (parentIds.isEmpty()) return Map.of();
        return visible(parentIds, viewer).stream().collect(Collectors.toMap(Status::id, Function.identity()));
    }

    /**
     * Pleroma's number for a thread, which it makes from a checksum too. Clients written in Java and Kotlin read it as a
     * signed 32-bit integer, so it can't be negative or use the top bit. The thread's own ID would give away the ID of its
     * first status, which the viewer might not be allowed to see.
     */
    private static @Nullable Integer conversationId(@Nullable UUID threadId) {
        if (threadId == null) return null;
        var checksum = new CRC32();
        checksum.update(threadId.toString().getBytes(StandardCharsets.US_ASCII));
        return (int) (checksum.getValue() & Integer.MAX_VALUE);
    }

    private List<Status> visible(List<UUID> ids, Optional<UUID> viewer) {
        return viewer.isPresent() ? statuses.findVisible(ids, viewer.get()) : statuses.findVisibleToAnyone(ids);
    }

    /**
     * The states in which Mastodon includes the quoted status, which a client hides behind a warning for the last three.
     */
    private static final Set<String> SHOWS_QUOTED = Set.of("accepted", "blocked_account", "blocked_domain", "muted_account");

    /**
     * @param visible whether the viewer can see the quoted status
     * @param hiding  why the viewer has hidden its author, if they have
     */
    private static String state(StatusQuote quote, boolean visible, Optional<BlockService.Hiding> hiding) {
        if (quote.state() != QuoteState.ACCEPTED) {
            return quote.state().value();
        }
        if (quote.isOfDeleted()) {
            return "deleted";
        }
        if (quote.quotedStatusId() == null) {
            return "pending";
        }
        if (!visible) {
            return "unauthorized";
        }
        return hiding.map(reason -> switch (reason) {
            case BLOCKED -> "blocked_account";
            case DOMAIN_BLOCKED -> "blocked_domain";
            case MUTED -> "muted_account";
        }).orElse("accepted");
    }

    private static StatusResponse.ShallowQuoteResponse shallow(StatusQuote quote) {
        var state = state(quote, true, Optional.empty());
        return new StatusResponse.ShallowQuoteResponse(state,
                state.equals("accepted") ? Objects.requireNonNull(quote.quotedStatusId()).toString() : null);
    }

    /**
     * Mastodon's QuoteApproval. A status from another server that has no policy is from one that can't be asked, which
     * anyone here can quote, so the audience is one that Mastodon's clients don't know.
     */
    private static StatusResponse.QuoteApprovalResponse approval(
            Status status, @Nullable QuoteApproval policy, boolean local, @Nullable QuoteDecision decision) {
        if (status.isReblog()) {
            return new StatusResponse.QuoteApprovalResponse(List.of(), List.of(), QuoteDecision.DENIED.value());
        }
        var decided = Objects.requireNonNull(decision, "Every status but a boost is decided");
        if (policy == null) {
            return new StatusResponse.QuoteApprovalResponse(local ? List.of() : List.of("unsupported_policy"), List.of(),
                    decided.value());
        }
        return new StatusResponse.QuoteApprovalResponse(audiences(policy.automatic()), audiences(policy.manual()),
                decided.value());
    }

    private static List<String> audiences(Set<QuoteApproval.Audience> audiences) {
        return audiences.stream()
                .map(audience -> audience == QuoteApproval.Audience.UNSUPPORTED ? "unsupported_policy" : audience.value())
                .sorted()
                .toList();
    }
}
