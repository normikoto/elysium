package dev.biribiri.elysium.federation.web;

import dev.biribiri.elysium.federation.http.FederationProperties;
import dev.biribiri.elysium.federation.outbound.Notes;
import dev.biribiri.elysium.federation.outbound.Persons;
import dev.biribiri.elysium.federation.vocab.Announce;
import dev.biribiri.elysium.federation.vocab.Application;
import dev.biribiri.elysium.federation.vocab.Create;
import dev.biribiri.elysium.federation.vocab.Emoji;
import dev.biribiri.elysium.federation.vocab.Like;
import dev.biribiri.elysium.federation.vocab.Note;
import dev.biribiri.elysium.federation.vocab.Hashtag;
import dev.biribiri.elysium.federation.vocab.OrderedCollection;
import dev.biribiri.elysium.federation.vocab.OrderedCollectionPage;
import dev.biribiri.elysium.federation.vocab.Person;
import dev.biribiri.elysium.federation.vocab.QuoteAuthorization;
import dev.biribiri.elysium.federation.vocab.ThreadCollection;
import dev.biribiri.elysium.federation.vocab.Tombstone;
import dev.biribiri.elysium.actor.Actor;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.actor.IdPage;
import dev.biribiri.elysium.actor.Ids;
import dev.biribiri.elysium.actor.InstanceActor;
import dev.biribiri.elysium.actor.InstanceBranding;
import dev.biribiri.elysium.actor.InstanceProperties;
import dev.biribiri.elysium.content.BoostService;
import dev.biribiri.elysium.content.CustomEmojis;
import dev.biribiri.elysium.content.LikeService;
import dev.biribiri.elysium.content.MediaAttachments;
import dev.biribiri.elysium.content.PollService;
import dev.biribiri.elysium.content.QuoteService;
import dev.biribiri.elysium.content.FeaturedTags;
import dev.biribiri.elysium.content.Status;
import dev.biribiri.elysium.content.StatusBoost;
import dev.biribiri.elysium.content.StatusLike;
import dev.biribiri.elysium.content.StatusPinService;
import dev.biribiri.elysium.content.StatusQuote;
import dev.biribiri.elysium.content.StatusService;
import dev.biribiri.elysium.graph.BlockService;
import dev.biribiri.elysium.graph.FollowEntry;
import dev.biribiri.elysium.graph.FollowService;
import io.swagger.v3.oas.annotations.ExternalDocumentation;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.jspecify.annotations.Nullable;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.stream.Collectors;

import static dev.biribiri.elysium.federation.vocab.ActivityStreams.ACTIVITY_JSON;
import static dev.biribiri.elysium.federation.vocab.ActivityStreams.ANY_LD_JSON;
import static dev.biribiri.elysium.federation.vocab.ActivityStreams.LD_JSON;

/**
 * The ActivityPub documents of local actors and statuses, and their collections, for other servers to fetch. Those that
 * only some can see are only served to a fetch signed by an actor that can see them.
 */
@RestController
@Tag(name = FederationDocs.ACTIVITYPUB_TAG, description = """
        ActivityPub documents and inboxes, for other servers. `FEDERATION.md` in the repository describes them in full.""",
        externalDocs = @ExternalDocumentation(url = "https://www.w3.org/TR/activitypub/"))
public class ActivityPubController {

    /**
     * For documents that only serve what anyone can see, so they don't read who signed the request.
     */
    private static final Optional<UUID> ANONYMOUS = Optional.empty();

    static final int COLLECTION_PAGE_SIZE = 40;

    private final ActorService actors;
    private final StatusService statuses;
    private final LikeService likes;
    private final BoostService boosts;
    private final FollowService follows;
    private final Notes notes;
    private final InstanceProperties instance;
    private final Persons persons;
    private final FetchSigners signers;
    private final MediaAttachments attachments;
    private final QuoteService quotes;
    private final PollService polls;
    private final StatusPinService pins;
    private final CustomEmojis emojis;
    private final FederationProperties federation;
    private final FeaturedTags featuredTags;
    private final BlockService blocks;
    private final AuthorizedFetch authorizedFetch;
    private final InstanceBranding branding;

    ActivityPubController(
            ActorService actors,
            StatusService statuses,
            LikeService likes,
            BoostService boosts,
            FollowService follows,
            Notes notes,
            InstanceProperties instance,
            Persons persons,
            FetchSigners signers,
            MediaAttachments attachments,
            QuoteService quotes,
            PollService polls,
            StatusPinService pins,
            CustomEmojis emojis,
            FederationProperties federation,
            FeaturedTags featuredTags,
            BlockService blocks,
            AuthorizedFetch authorizedFetch,
            InstanceBranding branding) {
        this.authorizedFetch = authorizedFetch;
        this.branding = branding;
        this.featuredTags = featuredTags;
        this.blocks = blocks;
        this.federation = federation;
        this.pins = pins;
        this.emojis = emojis;
        this.polls = polls;
        this.attachments = attachments;
        this.quotes = quotes;
        this.signers = signers;
        this.instance = instance;
        this.persons = persons;
        this.actors = actors;
        this.statuses = statuses;
        this.likes = likes;
        this.boosts = boosts;
        this.follows = follows;
        this.notes = notes;
    }

    @GetMapping(path = "/users/{username}", produces = {ACTIVITY_JSON, LD_JSON, ANY_LD_JSON})
    @Operation(
            operationId = "getActor",
            summary = "Fetch a user's actor document",
            description = """
                    A `Person`, or a `Service` for a user who marks the account as a bot, with an RSA 2048 \
                    `publicKey` identified as `{actor-uri}#main-key`, an Ed25519 \
                    `Multikey` in `assertionMethod` identified as `{actor-uri}#ed25519-key` (FEP-521a), followed by \
                    an ML-DSA-44 one identified as `{actor-uri}#mldsa44-key` if the server sends ML-DSA proofs, and the \
                    shared inbox at `/inbox` as `endpoints.sharedInbox`. Its canonical account address is in \
                    `webfinger` (FEP-2c59). The profile is in `name`, `summary` \
                    (HTML), `icon` and `image` (WebP `Image`s), and `attachment` (`PropertyValue`s), each left out \
                    if it's empty. `alsoKnownAs` lists the accounts that can move to this one, and `movedTo` is the \
                    account this one moved to, which it keeps working after. Misskey's `isCat` is true when the user \
                    says they're a cat. A suspended user's document is a `Person` with `suspended: true`, the same \
                    key, and no profile.

                    With authorized fetch on, an unsigned request gets a minimal document so peers can still read \
                    the keys. It includes `@context`, `id`, `type`, `preferredUsername`, `webfinger`, `inbox`, `outbox`, `followers`, \
                    `following`, `endpoints`, `publicKey`, and `assertionMethod`, plus `suspended` for a suspended user. \
                    Requests whose signatures cannot be accepted also get the minimal document. Requests signed with \
                    a key on a blocked domain or by a suspended or deleted actor get 403.

                    """
                    + FederationDocs.CONTENT_NEGOTIATION + "\n\n" + FederationDocs.VARIES_BY_SIGNATURE,
            parameters = @Parameter(name = "username", description = FederationDocs.USERNAME),
            responses = {
                    @ApiResponse(responseCode = "200", description = "The actor, or the profile page for HTML.",
                            content = {
                            @Content(mediaType = ACTIVITY_JSON, schema = @Schema(implementation = Person.class)),
                            @Content(mediaType = MediaType.TEXT_HTML_VALUE, schema = @Schema(type = "string"))
                    }),
                    @ApiResponse(responseCode = "404", description = "There's no such user."),
                    @ApiResponse(responseCode = "406", description = "The `Accept` header allows neither type."),
                    @ApiResponse(responseCode = "410", description = """
                            The user was deleted, with a `Tombstone` whose `formerType` is `Person`.""", content = {
                            @Content(mediaType = ACTIVITY_JSON, schema = @Schema(implementation = Tombstone.class)),
                    })
            })
    @SignedFetch(allowUnsigned = true)
    ResponseEntity<?> actor(@PathVariable String username, HttpServletRequest request) {
        var actor = actors.findAnyLocalByUsername(username);
        if (actor.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        // Unsigned, so that other servers can tell that the actor is gone, and process its Delete.
        if (actor.get().isDeleted()) {
            return ResponseEntity.status(HttpStatus.GONE).body(Tombstone.from(actor.get()));
        }
        // Blocked and suspended signers have already been refused, so anything else that isn't signed is answered as unsigned.
        if (authorizedFetch.required() && !(signers.check(request) instanceof FetchSigners.FetchSignature.Signed)) {
            return ResponseEntity.ok(persons.minimal(actor.get()));
        }
        // Not an error, because other servers take any answer that isn't this document as the actor being gone or broken.
        return ResponseEntity.ok(actor.get().isSuspended()
                ? persons.suspended(actor.get())
                : persons.of(actor.get()));
    }

    /**
     * There's no web page at this URL. Browsers can't send a signature from another origin, so that other sites can only
     * read what an unsigned request gets.
     */
    @CrossOrigin(allowedHeaders = HttpHeaders.ACCEPT)
    @GetMapping(path = "/users/{username}/followers", produces = {ACTIVITY_JSON, LD_JSON, ANY_LD_JSON})
    @Operation(
            operationId = "getFollowers",
            summary = "Fetch a user's followers",
            description = FederationDocs.COLLECTION,
            parameters = {
                    @Parameter(name = "username", description = FederationDocs.USERNAME),
                    @Parameter(name = "page", description = "Any value asks for a page rather than the collection."),
                    @Parameter(name = "max_id", description = "The cursor from a `next` link.")
            },
            responses = {
                    @ApiResponse(responseCode = "200", description = "The collection or the page.", content = {
                            @Content(mediaType = ACTIVITY_JSON, schema = @Schema(oneOf = {
                                    OrderedCollection.class, OrderedCollectionPage.class}))
                    }),
                    @ApiResponse(responseCode = "400", description = "`max_id` isn't valid."),
                    @ApiResponse(responseCode = "403", description = "The user is suspended."),
                    @ApiResponse(responseCode = "404", description = "There's no such user."),
                    @ApiResponse(responseCode = "406", description = "The `Accept` header doesn't allow JSON."),
                    @ApiResponse(responseCode = "410", description = "The user was deleted.")
            })
    @SignedFetch
    ResponseEntity<?> followers(
            @PathVariable String username,
            @RequestParam(required = false) String page,
            @RequestParam(name = "max_id", required = false) String maxId) {
        return collection(username, page, maxId, true);
    }

    /**
     * Like {@link #followers}.
     */
    @CrossOrigin(allowedHeaders = HttpHeaders.ACCEPT)
    @GetMapping(path = "/users/{username}/following", produces = {ACTIVITY_JSON, LD_JSON, ANY_LD_JSON})
    @Operation(
            operationId = "getFollowing",
            summary = "Fetch the actors a user follows",
            description = FederationDocs.COLLECTION,
            parameters = {
                    @Parameter(name = "username", description = FederationDocs.USERNAME),
                    @Parameter(name = "page", description = "Any value asks for a page rather than the collection."),
                    @Parameter(name = "max_id", description = "The cursor from a `next` link.")
            },
            responses = {
                    @ApiResponse(responseCode = "200", description = "The collection or the page.", content = {
                            @Content(mediaType = ACTIVITY_JSON, schema = @Schema(oneOf = {
                                    OrderedCollection.class, OrderedCollectionPage.class}))
                    }),
                    @ApiResponse(responseCode = "400", description = "`max_id` isn't valid."),
                    @ApiResponse(responseCode = "403", description = "The user is suspended."),
                    @ApiResponse(responseCode = "404", description = "There's no such user."),
                    @ApiResponse(responseCode = "406", description = "The `Accept` header doesn't allow JSON."),
                    @ApiResponse(responseCode = "410", description = "The user was deleted.")
            })
    @SignedFetch
    ResponseEntity<?> following(
            @PathVariable String username,
            @RequestParam(required = false) String page,
            @RequestParam(name = "max_id", required = false) String maxId) {
        return collection(username, page, maxId, false);
    }

    /**
     * Serves the collection, with a link to its first page, or a page of it when {@code page} is given. The pages go from
     * newest to oldest, and each links to the next by the last follow on it. An account that hides its collections only gets
     * its size served, even when a page is asked for.
     *
     * @param followers true for the followers collection, and false for following
     */
    private ResponseEntity<?> collection(
            String username, @Nullable String page, @Nullable String maxId, boolean followers) {
        var actor = actors.findAnyLocalByUsername(username);
        var unavailable = unavailable(actor);
        if (unavailable.isPresent()) {
            return unavailable.get();
        }
        var found = actor.get();
        var uri = followers ? Person.followersOf(found) : Person.followingOf(found);
        var total = followers ? follows.countFollowers(found.id()) : follows.countFollowing(found.id());
        if (actors.hidesCollections(found.id())) {
            return ResponseEntity.ok(OrderedCollection.ofSize(uri, total));
        }
        if (page == null) {
            return ResponseEntity.ok(OrderedCollection.paged(uri, total, pageUri(uri, null)));
        }
        Optional<UUID> cursor = Optional.empty();
        if (maxId != null) {
            cursor = Ids.parse(maxId);
            if (cursor.isEmpty()) {
                return ResponseEntity.badRequest().build();
            }
        }
        var selection = new IdPage(COLLECTION_PAGE_SIZE, cursor.orElse(null), null, null);
        var entries = followers ? follows.followers(found.id(), selection) : follows.following(found.id(), selection);
        var next = entries.size() == COLLECTION_PAGE_SIZE ? pageUri(uri, entries.getLast().followId()) : null;
        return ResponseEntity.ok(OrderedCollectionPage.of(
                pageUri(uri, cursor.orElse(null)), total, uri, next, entries.stream().map(FollowEntry::actorUri).toList()));
    }

    /**
     * Like {@link #followers}. Only statuses that anyone can see are listed, so the signature is only checked when it's
     * required.
     */
    @CrossOrigin(allowedHeaders = HttpHeaders.ACCEPT)
    @GetMapping(path = "/users/{username}/outbox", produces = {ACTIVITY_JSON, LD_JSON, ANY_LD_JSON})
    @Operation(
            operationId = "getOutbox",
            summary = "Fetch a user's outbox",
            description = FederationDocs.OUTBOX,
            parameters = {
                    @Parameter(name = "username", description = FederationDocs.USERNAME),
                    @Parameter(name = "page", description = "Any value asks for a page rather than the collection."),
                    @Parameter(name = "max_id", description = "The cursor from a `next` link.")
            },
            responses = {
                    @ApiResponse(responseCode = "200", description = "The collection or the page.", content = {
                            @Content(mediaType = ACTIVITY_JSON, schema = @Schema(oneOf = {
                                    OrderedCollection.class, OrderedCollectionPage.class}))
                    }),
                    @ApiResponse(responseCode = "400", description = "`max_id` isn't valid."),
                    @ApiResponse(responseCode = "403", description = "The user is suspended."),
                    @ApiResponse(responseCode = "404", description = "There's no such user."),
                    @ApiResponse(responseCode = "406", description = "The `Accept` header doesn't allow JSON."),
                    @ApiResponse(responseCode = "410", description = "The user was deleted.")
            })
    @SignedFetch
    ResponseEntity<?> outbox(
            @PathVariable String username,
            @RequestParam(required = false) String page,
            @RequestParam(name = "max_id", required = false) String maxId) {
        var actor = actors.findAnyLocalByUsername(username);
        var unavailable = unavailable(actor);
        if (unavailable.isPresent()) {
            return unavailable.get();
        }
        var author = actor.get();
        var uri = Objects.requireNonNull(author.outboxUri(), "A local actor has an outbox");
        var total = statuses.countVisibleToAnyone(author.id());
        if (page == null) {
            return ResponseEntity.ok(OrderedCollection.paged(uri, total, pageUri(uri, null)));
        }
        var cursor = maxId == null ? Optional.<UUID>empty() : Ids.parse(maxId);
        if (maxId != null && cursor.isEmpty()) {
            return ResponseEntity.badRequest().build();
        }
        var entries = statuses.findByAccount(author.id(), ANONYMOUS, false, false,
                new IdPage(COLLECTION_PAGE_SIZE, cursor.orElse(null), null, null));
        // A boost whose status can't be listed is left out, but still moves the cursor, so a page can be short.
        var next = entries.size() == COLLECTION_PAGE_SIZE ? pageUri(uri, entries.getLast().id()) : null;
        return ResponseEntity.ok(OrderedCollectionPage.of(
                pageUri(uri, cursor.orElse(null)), total, uri, next, outboxItems(author, entries)));
    }

    /**
     * Like {@link #outbox}, but a signer is also shown the followers-only pins it could fetch as {@code Note}s. Mastodon
     * lists those by ID to any follower, and then serves them to any follower. Here a follower isn't always served one,
     * so they're embedded only for those it would be, which tells nobody else that they exist.
     */
    @CrossOrigin(allowedHeaders = HttpHeaders.ACCEPT)
    @GetMapping(path = "/users/{username}/collections/featured", produces = {ACTIVITY_JSON, LD_JSON, ANY_LD_JSON})
    @Operation(
            operationId = "getFeatured",
            summary = "Fetch a user's pinned statuses",
            description = FederationDocs.FEATURED,
            parameters = @Parameter(name = "username", description = FederationDocs.USERNAME),
            responses = {
                    @ApiResponse(responseCode = "200", description = "The collection.", content = {
                            @Content(mediaType = ACTIVITY_JSON, schema = @Schema(implementation = OrderedCollection.class))
                    }),
                    @ApiResponse(responseCode = "403", description = "The user is suspended."),
                    @ApiResponse(responseCode = "404", description = "There's no such user."),
                    @ApiResponse(responseCode = "406", description = "The `Accept` header doesn't allow JSON."),
                    @ApiResponse(responseCode = "410", description = "The user was deleted.")
            })
    @SignedFetch
    ResponseEntity<?> featured(@PathVariable String username, HttpServletRequest request) {
        var signer = signers.signer(request).map(Actor::id);
        var actor = actors.findAnyLocalByUsername(username);
        var unavailable = unavailable(actor);
        if (unavailable.isPresent()) {
            return unavailable.get();
        }
        var author = actor.get();
        var pinned = pins.findFetchablePinned(author.id(), signer);
        var notesById = notesOf(author, pinned);
        var ok = ResponseEntity.ok();
        if (pinned.stream().anyMatch(status -> !status.isVisibleTo(ANONYMOUS))) {
            ok.cacheControl(CacheControl.noStore().cachePrivate());
        }
        return ok.body(OrderedCollection.of(Person.featuredOf(author),
                pinned.stream()
                        .map(status -> Objects.requireNonNull(notesById.get(status.id()), "notesOf has every status")
                                .withoutContext())
                        .toList()));
    }

    /**
     * Mastodon reads this to show the user's featured tags. Everyone can see them on the profile, but a signer the user
     * blocks is shown none, as on Mastodon.
     */
    @CrossOrigin(allowedHeaders = HttpHeaders.ACCEPT)
    @GetMapping(path = "/users/{username}/collections/tags", produces = {ACTIVITY_JSON, LD_JSON, ANY_LD_JSON})
    @Operation(
            operationId = "getFeaturedTagsCollection",
            summary = "Fetch the hashtags a user features",
            description = FederationDocs.FEATURED_TAGS,
            parameters = @Parameter(name = "username", description = FederationDocs.USERNAME),
            responses = {
                    @ApiResponse(responseCode = "200", description = "The collection.", content = {
                            @Content(mediaType = ACTIVITY_JSON, schema = @Schema(implementation = OrderedCollection.class))
                    }),
                    @ApiResponse(responseCode = "403", description = "The user is suspended."),
                    @ApiResponse(responseCode = "404", description = "There's no such user."),
                    @ApiResponse(responseCode = "406", description = "The `Accept` header doesn't allow JSON."),
                    @ApiResponse(responseCode = "410", description = "The user was deleted.")
            })
    @SignedFetch
    ResponseEntity<?> featuredTags(@PathVariable String username, HttpServletRequest request) {
        var signer = signers.signer(request);
        var actor = actors.findAnyLocalByUsername(username);
        var unavailable = unavailable(actor);
        if (unavailable.isPresent()) {
            return unavailable.get();
        }
        var author = actor.get();
        var refused = signer.isPresent() && !blocks.refusingSender(List.of(author.id()), signer.get().uri()).isEmpty();
        var tags = refused
                ? List.<Hashtag>of()
                : featuredTags.featured(author.id()).stream().map(tag -> Hashtag.of(tag.name(), instance)).toList();
        return ResponseEntity.ok(OrderedCollection.ofHashtags(Person.featuredTagsOf(author), tags));
    }

    private List<Object> outboxItems(Actor author, List<Status> entries) {
        var notesById = notesOf(author, entries.stream().filter(status -> !status.isReblog()).toList());
        var boosted = statuses.findVisibleToAnyone(entries.stream().filter(Status::isReblog).map(Status::reblogOfId).toList())
                .stream().collect(Collectors.toMap(Status::id, Function.identity()));
        var boostedAuthors = activeActors(boosted.values().stream().map(Status::actorId).distinct().toList());
        var items = new ArrayList<Object>();
        for (var status : entries) {
            if (!status.isReblog()) {
                items.add(Create.of(Objects.requireNonNull(notesById.get(status.id()), "notesOf has every status"))
                        .withoutContext());
                continue;
            }
            var original = boosted.get(status.reblogOfId());
            var originalAuthor = original == null ? null : boostedAuthors.get(original.actorId());
            if (original != null && originalAuthor != null) {
                items.add(Announce.fromHere(status.uri(), author, original.uri(), originalAuthor, status.visibility(),
                        status.publishedAt()).withoutContext());
            }
        }
        return items;
    }

    /**
     * @param written statuses the author wrote, rather than boosted
     */
    private Map<UUID, Note> notesOf(Actor author, List<Status> written) {
        var noteIds = written.stream().map(Status::id).toList();
        var mentions = statuses.findMentions(noteIds);
        var tags = statuses.findTags(noteIds);
        var media = attachments.findByStatuses(noteIds);
        var quoteRows = quotes.findAll(noteIds);
        var pollsById = polls.findAll(noteIds, Optional.empty());
        // Not activeActors, since a Note keeps naming the author it quotes after they're suspended or deleted.
        var quotedAuthors = actors.findByIds(quoteRows.values().stream().map(StatusQuote::quotedAccountId)
                        .filter(Objects::nonNull).distinct().toList())
                .stream().collect(Collectors.toMap(Actor::id, Function.identity()));
        var found = new HashMap<UUID, Note>();
        for (var status : written) {
            var quote = Optional.ofNullable(quoteRows.get(status.id()));
            found.put(status.id(), notes.of(status, author, mentions.getOrDefault(status.id(), List.of()),
                    tags.getOrDefault(status.id(), List.of()), media.getOrDefault(status.id(), List.of()),
                    quote, quote.map(StatusQuote::quotedAccountId).map(quotedAuthors::get),
                    Optional.ofNullable(pollsById.get(status.id()))));
        }
        return found;
    }

    /**
     * The instance actor posts nothing, but its document advertises an outbox, as ActivityPub requires of an actor.
     */
    @CrossOrigin
    @GetMapping(path = InstanceActor.PATH + "/outbox", produces = {ACTIVITY_JSON, LD_JSON, ANY_LD_JSON})
    @Operation(
            operationId = "getInstanceActorOutbox",
            summary = "Fetch the server's own actor's outbox",
            description = "An empty `OrderedCollection`.\n\n" + FederationDocs.DOCUMENT + "\n\n" + FederationDocs.UNSIGNED,
            responses = @ApiResponse(responseCode = "200", description = "The collection.", content = {
                    @Content(mediaType = ACTIVITY_JSON, schema = @Schema(implementation = OrderedCollection.class)),
            }))
    OrderedCollection instanceActorOutbox() {
        return OrderedCollection.ofSize(actors.instanceActor().outboxUri(), 0);
    }

    /**
     * The answer for a user's collection or quote approval when the user can't be served.
     *
     * @return empty if the user exists and is active
     */
    private static Optional<ResponseEntity<?>> unavailable(Optional<Actor> actor) {
        if (actor.isEmpty()) {
            return Optional.of(ResponseEntity.notFound().build());
        }
        if (!actor.get().isActive()) {
            return Optional.of(ResponseEntity.status(actor.get().isDeleted() ? HttpStatus.GONE : HttpStatus.FORBIDDEN).build());
        }
        return Optional.empty();
    }

    private static URI pageUri(URI collection, @Nullable UUID maxId) {
        var builder = UriComponentsBuilder.fromUri(collection).queryParam("page", "true");
        if (maxId != null) {
            builder.queryParam("max_id", maxId);
        }
        return builder.build().toUri();
    }

    @GetMapping(path = "/users/{username}/statuses/{id}/likes", produces = {ACTIVITY_JSON, LD_JSON, ANY_LD_JSON})
    @Operation(operationId = "getStatusLikes", summary = "Fetch a status's likes",
            description = """
                    An `OrderedCollection` with `totalItems` and a `first` page at `?page=true`. Pages contain up to \
                    40 `Like` activities, newest first, with `max_id` cursors. The collection is available for public \
                    and unlisted posts only. Private, direct, and deleted posts get 404.

                    The collection excludes suspended or deleted actors and actors on blocked domains. HTML requests \
                    redirect to the post's page.

                    """ + FederationDocs.NEGOTIATED,
            responses = {
                    @ApiResponse(responseCode = "200", description = "The collection or its page."),
                    @ApiResponse(responseCode = "400", description = "The cursor is invalid."),
                    @ApiResponse(responseCode = "403", description = "The author is suspended."),
                    @ApiResponse(responseCode = "404", description = "No publicly fetchable post by this author."),
                    @ApiResponse(responseCode = "406", description = "The Accept header allows neither type.")
            })
    @SignedFetch
    ResponseEntity<?> likes(@PathVariable String username, @PathVariable String id,
                            @RequestParam(required = false) String page,
                            @RequestParam(name = "max_id", required = false) String maxId) {
        return collectionOf(username, id, (status, author) -> {
            var uri = URI.create(status.uri() + "/likes");
            var total = likes.count(status.id());
            if (page == null) return ResponseEntity.ok(OrderedCollection.paged(uri, total, pageUri(uri, null)));
            var cursor = maxId == null ? Optional.<UUID>empty() : Ids.parse(maxId);
            if (maxId != null && cursor.isEmpty()) return ResponseEntity.badRequest().build();
            // One extra item makes next accurate for a full final page.
            var selection = likes.page(status.id(), cursor.orElse(null), COLLECTION_PAGE_SIZE + 1);
            var entries = selection.stream().limit(COLLECTION_PAGE_SIZE).toList();
            var next = selection.size() > COLLECTION_PAGE_SIZE ? pageUri(uri, entries.getLast().id()) : null;
            var people = activeActors(entries.stream().map(StatusLike::actorId).toList());
            var items = entries.stream().filter(entry -> people.containsKey(entry.actorId()))
                    .map(entry -> Like.of(entry.activityUri(),
                            Objects.requireNonNull(people.get(entry.actorId()), "Only active likers are kept").uri(),
                            status.uri(), author.uri()).withoutContext())
                    .toList();
            return ResponseEntity.ok(OrderedCollectionPage.of(pageUri(uri, cursor.orElse(null)), total, uri, next, items));
        });
    }

    @GetMapping(path = "/users/{username}/statuses/{id}/shares", produces = {ACTIVITY_JSON, LD_JSON, ANY_LD_JSON})
    @Operation(operationId = "getStatusShares", summary = "Fetch a status's boosts",
            description = """
                    An `OrderedCollection` with `totalItems` and a `first` page at `?page=true`. Pages contain up to \
                    40 `Announce` activities, newest first, with `max_id` cursors. The collection is available for public \
                    and unlisted posts only. Private, direct, and deleted posts get 404.

                    Only public and unlisted boosts appear in the list and count, each addressed only to the public. \
                    The collection excludes suspended or deleted actors and actors on blocked domains. HTML requests \
                    redirect to the post's page.

                    """ + FederationDocs.NEGOTIATED,
            responses = {
                    @ApiResponse(responseCode = "200", description = "The collection or its page."),
                    @ApiResponse(responseCode = "400", description = "The cursor is invalid."),
                    @ApiResponse(responseCode = "403", description = "The author is suspended."),
                    @ApiResponse(responseCode = "404", description = "No publicly fetchable post by this author."),
                    @ApiResponse(responseCode = "406", description = "The Accept header allows neither type.")
            })
    @SignedFetch
    ResponseEntity<?> shares(@PathVariable String username, @PathVariable String id,
                             @RequestParam(required = false) String page,
                             @RequestParam(name = "max_id", required = false) String maxId) {
        return collectionOf(username, id, (status, author) -> {
            var uri = URI.create(status.uri() + "/shares");
            var total = boosts.countPublic(status.id());
            if (page == null) return ResponseEntity.ok(OrderedCollection.paged(uri, total, pageUri(uri, null)));
            var cursor = maxId == null ? Optional.<UUID>empty() : Ids.parse(maxId);
            if (maxId != null && cursor.isEmpty()) return ResponseEntity.badRequest().build();
            var selection = boosts.pagePublic(status.id(), cursor.orElse(null), COLLECTION_PAGE_SIZE + 1);
            var entries = selection.stream().limit(COLLECTION_PAGE_SIZE).toList();
            var next = selection.size() > COLLECTION_PAGE_SIZE ? pageUri(uri, entries.getLast().id()) : null;
            var people = activeActors(entries.stream().map(StatusBoost::actorId).toList());
            var items = entries.stream().filter(entry -> people.containsKey(entry.actorId()))
                    .map(entry -> Announce.inCollection(entry.uri().toString(),
                            Objects.requireNonNull(people.get(entry.actorId()), "Only active boosters are kept").uri(),
                            status.uri(), entry.visibility(), entry.publishedAt()))
                    .toList();
            return ResponseEntity.ok(OrderedCollectionPage.of(pageUri(uri, cursor.orElse(null)), total, uri, next, items));
        });
    }

    @GetMapping(path = "/users/{username}/statuses/{id}/context", produces = {ACTIVITY_JSON, LD_JSON, ANY_LD_JSON})
    @Operation(operationId = "getStatusThread", summary = "Fetch the posts in a thread",
            description = """
                    FEP-f228's collection of posts, which the `context` of each post in the thread names: an \
                    `OrderedCollection` with `attributedTo` (the thread's author), `totalItems`, and a `first` page at \
                    `?page=true`. Pages contain up to 40 post IDs, oldest first, starting with the post that starts the \
                    thread, with `min_id` cursors. Replies from other servers are listed by their own IDs.

                    Only a public or unlisted post that isn't a reply has the collection. Others get 404. It lists the \
                    public and unlisted replies under it, up to 40 replies deep. A reply that isn't public or unlisted \
                    is left out, and so are the replies under it. The collection excludes suspended or deleted authors \
                    and authors on blocked domains. HTML requests redirect to the post's page.

                    """ + FederationDocs.NEGOTIATED,
            responses = {
                    @ApiResponse(responseCode = "200", description = "The collection or its page."),
                    @ApiResponse(responseCode = "400", description = "The cursor is invalid."),
                    @ApiResponse(responseCode = "403", description = "The author is suspended."),
                    @ApiResponse(responseCode = "404", description = "No publicly fetchable post by this author starts a thread."),
                    @ApiResponse(responseCode = "406", description = "The Accept header allows neither type.")
            })
    @SignedFetch
    ResponseEntity<?> thread(@PathVariable String username, @PathVariable String id,
                             @RequestParam(required = false) String page,
                             @RequestParam(name = "min_id", required = false) String minId) {
        return collectionOf(username, id, (status, author) -> {
            if (statuses.findOpenThreadRoot(status).filter(root -> root.id().equals(status.id())).isEmpty()) {
                return ResponseEntity.notFound().build();
            }
            var uri = Note.threadOf(status);
            var total = statuses.countOpenThread(status.id());
            if (page == null) {
                return ResponseEntity.ok(ThreadCollection.of(uri, author.uri(), total, threadPageUri(uri, null)));
            }
            var cursor = minId == null ? Optional.<UUID>empty() : Ids.parse(minId);
            if (minId != null && cursor.isEmpty()) return ResponseEntity.badRequest().build();
            var selection = statuses.findOpenThread(status.id(), cursor.orElse(null), COLLECTION_PAGE_SIZE + 1);
            var entries = selection.stream().limit(COLLECTION_PAGE_SIZE).toList();
            var next = selection.size() > COLLECTION_PAGE_SIZE ? threadPageUri(uri, entries.getLast().id()) : null;
            var items = entries.stream().map(Status::uri).toList();
            return ResponseEntity.ok(
                    OrderedCollectionPage.of(threadPageUri(uri, cursor.orElse(null)), total, uri, next, items));
        });
    }

    /**
     * A thread's pages go forward from the oldest, so that each reply comes after its parent.
     */
    private static URI threadPageUri(URI collection, @Nullable UUID minId) {
        var builder = UriComponentsBuilder.fromUri(collection).queryParam("page", "true");
        if (minId != null) {
            builder.queryParam("min_id", minId);
        }
        return builder.build().toUri();
    }

    /**
     * Answers for a collection of a local status that anyone can see. Others get a 404, like the status itself.
     */
    private ResponseEntity<?> collectionOf(
            String username, String id, BiFunction<Status, Actor, ResponseEntity<?>> collection) {
        var author = actors.findAnyLocalByUsername(username);
        var statusId = Ids.parse(id);
        if (author.isEmpty() || statusId.isEmpty() || author.get().isDeleted()) return ResponseEntity.notFound().build();
        if (author.get().isSuspended()) return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        return statuses.findVisible(statusId.get(), ANONYMOUS)
                .filter(status -> !status.isReblog() && status.actorId().equals(author.get().id()))
                .map(status -> collection.apply(status, author.get()))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    private Map<UUID, Actor> activeActors(List<UUID> ids) {
        return actors.findByIds(ids).stream()
                .filter(Actor::isActive)
                .collect(Collectors.toMap(Actor::id, Function.identity()));
    }

    /**
     * This must never be a {@link SignedFetch}, which explains why.
     */
    @CrossOrigin
    @GetMapping(path = InstanceActor.PATH, produces = {ACTIVITY_JSON, LD_JSON, ANY_LD_JSON})
    @Operation(
            operationId = "getInstanceActor",
            summary = "Fetch the server's own actor document",
            description = """
                    An `Application` with the `preferredUsername` `""" + InstanceActor.USERNAME + """
                    `, for signing requests that no user is behind, such as fetches of keys and actor documents. Its \
                    key is identified as `{actor-uri}#main-key`, its Ed25519 `Multikey` in `assertionMethod` as \
                    `{actor-uri}#ed25519-key`, followed by an ML-DSA-44 one as `{actor-uri}#mldsa44-key` if the \
                    server sends ML-DSA proofs, and its `url` is the front page. Its `name` is the name admins set, or \
                    the domain, and its `icon` is the WebP icon admins set, if there is one. Its canonical account \
                    address is in `webfinger` (FEP-2c59). It can't be followed, so a `Follow` of it is ignored. It never needs a signature.

                    """ + FederationDocs.DOCUMENT,
            responses = @ApiResponse(responseCode = "200", description = "The actor.", content = {
                    @Content(mediaType = ACTIVITY_JSON, schema = @Schema(implementation = Application.class)),
            }))
    Application instanceActor() {
        return Application.from(
                actors.instanceActor(), instance.sharedInboxUri(), federation.mlDsaProofs(), branding.current());
    }

    @CrossOrigin
    @GetMapping(path = "/emojis/{id}", produces = {ACTIVITY_JSON, LD_JSON, ANY_LD_JSON})
    @Operation(
            operationId = "getEmoji",
            summary = "Fetch one of the server's custom emoji",
            description = """
                    An `Emoji`, as one is in a `tag`: its `name` is the shortcode with colons, and its `icon` is a WebP \
                    `Image`. This is the `id` of each of this server's emoji, which is never reused. Another server's \
                    emoji aren't served here.

                    """ + FederationDocs.DOCUMENT,
            parameters = @Parameter(name = "id", description = "The emoji's ID."),
            responses = {
                    @ApiResponse(responseCode = "200", description = "The emoji.", content = {
                            @Content(mediaType = ACTIVITY_JSON, schema = @Schema(implementation = Emoji.class))
                    }),
                    @ApiResponse(responseCode = "404", description = "There's no such emoji, or it was removed.")
            })
    ResponseEntity<Emoji> emoji(@PathVariable String id) {
        return Ids.parse(id).flatMap(emojis::findLocal)
                .map(emoji -> ResponseEntity.ok(Emoji.document(emoji, instance)))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @GetMapping(path = "/users/{username}/quote_authorizations/{id}", produces = {ACTIVITY_JSON, LD_JSON, ANY_LD_JSON})
    @Operation(
            operationId = "getQuoteAuthorization",
            summary = "Fetch a quote's approval",
            description = """
                    A FEP-044f `QuoteAuthorization`, which shows that the user approved a quote of their status. It \
                    names the quote as `interactingObject` and the quoted status as `interactionTarget`, and embeds \
                    neither. It's served for as long as the approval stands, and then gets 404. One for a public or \
                    unlisted quote is served to anyone, and one for a followers-only or direct quote only to a \
                    signer who can see the quote.

                    A signature is only required if the server requires signed fetches.

                    """
                    + FederationDocs.DOCUMENT + "\n\n" + FederationDocs.VARIES_BY_SIGNATURE,
            parameters = {
                    @Parameter(name = "username", description = "The quoted author's username, matched case-insensitively."),
                    @Parameter(name = "id", description = "The approval's ID.")
            },
            responses = {
                    @ApiResponse(responseCode = "200", description = "The `QuoteAuthorization`.", content = {
                            @Content(mediaType = ACTIVITY_JSON, schema = @Schema(implementation = QuoteAuthorization.class))
                    }),
                    @ApiResponse(responseCode = "403", description = "The user is suspended."),
                    @ApiResponse(responseCode = "404", description = """
                            There's no such approval by this user, it's been revoked, or the signer can't see the \
                            quote."""),
                    @ApiResponse(responseCode = "406", description = "The `Accept` header allows neither type."),
                    @ApiResponse(responseCode = "410", description = "The user was deleted.")
            })
    @SignedFetch
    ResponseEntity<?> quoteAuthorization(
            @PathVariable String username,
            @PathVariable String id,
            HttpServletRequest request) {
        var signer = signers.signer(request).map(Actor::id);
        var author = actors.findAnyLocalByUsername(username);
        var unavailable = unavailable(author);
        if (unavailable.isPresent()) {
            return unavailable.get();
        }
        var stampId = Ids.parse(id);
        if (stampId.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        var stamp = quotes.findStampFor(stampId.get(), author.get().id(), signer);
        if (stamp.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        var ok = ResponseEntity.ok();
        if (!stamp.get().quoting().isVisibleTo(ANONYMOUS)) {
            ok.cacheControl(CacheControl.noStore().cachePrivate());
        }
        return ok.body(QuoteAuthorization.of(QuoteAuthorization.idFor(author.get().uri(), stampId.get()),
                author.get().uri(), stamp.get().quoting().uri(), stamp.get().quoted().uri()));
    }

    @GetMapping(path = "/users/{username}/statuses/{id}", produces = {ACTIVITY_JSON, LD_JSON, ANY_LD_JSON})
    @Operation(
            operationId = "getNote",
            summary = "Fetch a status as a Note",
            description = """
                    Public and unlisted statuses are `Note` objects. A signature is read if there is one, and only \
                    required if the server requires signed fetches. A private status is only served to a signer who \
                    follows its author and was sent it, or that it mentions, and a direct one to a signer it \
                    mentions. A signature that can't be accepted is otherwise answered as if there were none.

                    A deleted public or unlisted status gets 410 with a `Tombstone`, and a deleted private or \
                    direct one a 404. Answers have `Vary: Signature`, and a private or direct `Note` has \
                    `Cache-Control: no-store, private`, as does every signed answer when signatures are required. A \
                    browser can't send a `Signature` header from another origin.

                    """ + FederationDocs.CONTENT_NEGOTIATION,
            parameters = {
                    @Parameter(name = "username", description = "The author's username, matched case-insensitively."),
                    @Parameter(name = "id", description = "The status's ID.")
            },
            responses = {
                    @ApiResponse(responseCode = "200", description = "The `Note`, or the status's page for HTML.",
                            content = {
                            @Content(mediaType = ACTIVITY_JSON, schema = @Schema(implementation = Note.class)),
                            @Content(mediaType = MediaType.TEXT_HTML_VALUE, schema = @Schema(type = "string"))
                    }),
                    @ApiResponse(responseCode = "403", description = "The author is suspended."),
                    @ApiResponse(responseCode = "404", description = """
                            There's no such status by this author, or the signer can't see it."""),
                    @ApiResponse(responseCode = "406", description = "The `Accept` header allows neither type."),
                    @ApiResponse(responseCode = "410", description = """
                            The status was deleted, with a `Tombstone` whose `formerType` is `Note`, or the author \
                            was deleted, which gives the same answer for any ID.""", content = {
                            @Content(mediaType = ACTIVITY_JSON, schema = @Schema(implementation = Tombstone.class)),
                    })
            })
    @SignedFetch
    ResponseEntity<?> note(
            @PathVariable String username,
            @PathVariable String id,
            HttpServletRequest request) {
        // Before anything is looked up, so that how long this takes doesn't depend on whether a private status exists.
        var signer = signers.signer(request).map(Actor::id);
        var author = actors.findAnyLocalByUsername(username);
        var statusId = Ids.parse(id);
        if (author.isEmpty() || statusId.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        if (author.get().isDeleted()) {
            var uri = URI.create(author.get().uri() + "/statuses/" + statusId.get());
            return ResponseEntity.status(HttpStatus.GONE).body(Tombstone.ofStatus(uri, author.get()));
        }
        // Not a 404 or 410, which other servers can take as the status having been deleted, when this can be undone.
        if (author.get().isSuspended()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        var status = statuses.findFetchable(statusId.get(), signer)
                // Otherwise any account's URL could serve this status. A boost has no object of its own to serve.
                .filter(found -> !found.isReblog() && found.actorId().equals(author.get().id()));
        if (status.isPresent()) {
            var ok = ResponseEntity.ok();
            if (!status.get().isVisibleTo(ANONYMOUS)) {
                // Only the signer could see this. Said here rather than left to Spring Security's default, which would
                // stop applying if Notes were ever made cacheable.
                ok.cacheControl(CacheControl.noStore().cachePrivate());
            }
            return ok.body(notes.of(status.get(), author.get()));
        }
        return statuses.findTombstone(statusId.get(), author.get().id())
                .<ResponseEntity<?>>map(deleted -> ResponseEntity.status(HttpStatus.GONE).body(Tombstone.from(deleted)))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }
}
