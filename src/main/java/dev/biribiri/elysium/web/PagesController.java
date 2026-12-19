package dev.biribiri.elysium.web;

import dev.biribiri.elysium.actor.AccountFilter;
import dev.biribiri.elysium.actor.Actor;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.actor.Ids;
import dev.biribiri.elysium.actor.InstanceBranding;
import dev.biribiri.elysium.actor.InstanceDescription;
import dev.biribiri.elysium.actor.InstanceProperties;
import dev.biribiri.elysium.actor.Profile;
import dev.biribiri.elysium.actor.ProfileService;
import dev.biribiri.elysium.actor.RegistrationProperties;
import dev.biribiri.elysium.auth.Role;
import dev.biribiri.elysium.auth.RoleBadges;
import dev.biribiri.elysium.auth.Staff;
import dev.biribiri.elysium.content.AccountSearch;
import dev.biribiri.elysium.content.BoostService;
import dev.biribiri.elysium.content.BoostStats;
import dev.biribiri.elysium.content.CustomEmoji;
import dev.biribiri.elysium.content.CustomEmojis;
import dev.biribiri.elysium.content.LikeService;
import dev.biribiri.elysium.content.LikeStats;
import dev.biribiri.elysium.content.MediaAttachments;
import dev.biribiri.elysium.content.ReadingPreferences;
import dev.biribiri.elysium.content.ReadingPreferences.Reading;
import dev.biribiri.elysium.content.PollService;
import dev.biribiri.elysium.content.QuoteService;
import dev.biribiri.elysium.content.QuoteState;
import dev.biribiri.elysium.content.Status;
import dev.biribiri.elysium.content.StatusOrigin;
import dev.biribiri.elysium.actor.IdPage;
import dev.biribiri.elysium.content.StatusPinService;
import dev.biribiri.elysium.content.StatusQuote;
import dev.biribiri.elysium.content.StatusSearch;
import dev.biribiri.elysium.content.StatusService;
import dev.biribiri.elysium.content.TagFilter;
import dev.biribiri.elysium.ratelimit.ClientAddresses;
import dev.biribiri.elysium.ratelimit.RateLimiter;
import dev.biribiri.elysium.graph.BlockService;
import dev.biribiri.elysium.graph.FollowService;
import dev.biribiri.elysium.text.Hashtags;
import com.github.benmanes.caffeine.cache.Ticker;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import dev.biribiri.elysium.text.EmojiHtml;
import dev.biribiri.elysium.timeline.TimelineService;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.accept.ContentNegotiationManager;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.server.ResponseStatusException;

import java.security.Principal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Locale;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Pages read as an anonymous viewer, even with a login session, so that a page someone shares shows everyone the same.
 * A status's own page is the exception: it's where apps link every status but a boost, so it shows the logged-in account
 * what it could see in the API. A profile's follow controls are the other: they're the viewer's own, and change nothing
 * else on the page. Search is another: only a logged-in account can search posts, and it finds what that account
 * could find in the API. The last is how posts are shown: a logged-in account's reading preferences decide which media
 * and content warnings start hidden, though not which posts are there.
 */
@Controller
class PagesController {

    private static final Optional<UUID> ANONYMOUS = Optional.empty();

    /**
     * As many statuses as a client gets by default.
     */
    private static final int PAGE_SIZE = 20;

    // An offset still has to sort and count the matches it skips.
    private static final int MAX_TAG_SEARCH_RESULTS = 200;

    /**
     * Searches without a login, per address, as the API's anonymous limit allows. Without one, a client could page through
     * every account and hashtag here, which the API's limit exists to prevent.
     */
    private static final int ANONYMOUS_SEARCHES = 300;
    private static final Duration ANONYMOUS_SEARCH_WINDOW = Duration.ofMinutes(5);
    private static final int MAX_TRACKED_ADDRESSES = 100_000;

    private static final DateTimeFormatter JOINED = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH);

    private final ActorService actors;
    private final StatusService statuses;
    private final InstanceProperties instance;
    private final InstanceDescription description;
    private final InstanceBranding branding;
    private final ContentNegotiationManager contentNegotiation;
    private final RegistrationProperties registration;
    private final ProfileService profiles;
    private final MediaAttachments attachments;
    private final PollService polls;
    private final StatusPinService pins;
    private final CustomEmojis emojis;
    private final LocalEmojiUrls emojiUrls;
    private final Staff staff;
    private final RoleBadges roleBadges;
    private final FollowService follows;
    private final LikeService likes;
    private final BoostService boosts;
    private final TimelineService timelines;
    private final QuoteService quotes;
    private final BlockService blocks;
    private final AccountSearch accountSearch;
    private final StatusSearch statusSearch;
    private final ClientAddresses clients;
    private final RateLimiter anonymousSearches;
    private final ReadingPreferences readingPreferences;

    PagesController(
            ActorService actors,
            StatusService statuses,
            InstanceProperties instance,
            InstanceDescription description,
            InstanceBranding branding,
            ContentNegotiationManager contentNegotiation,
            RegistrationProperties registration,
            ProfileService profiles,
            MediaAttachments attachments,
            PollService polls,
            StatusPinService pins,
            CustomEmojis emojis,
            LocalEmojiUrls emojiUrls,
            Staff staff,
            FollowService follows,
            LikeService likes,
            BoostService boosts,
            TimelineService timelines,
            QuoteService quotes,
            BlockService blocks,
            AccountSearch accountSearch,
            StatusSearch statusSearch,
            ClientAddresses clients,
            ReadingPreferences readingPreferences,
            RoleBadges roleBadges) {
        this.readingPreferences = readingPreferences;
        this.roleBadges = roleBadges;
        this.timelines = timelines;
        this.quotes = quotes;
        this.blocks = blocks;
        this.accountSearch = accountSearch;
        this.statusSearch = statusSearch;
        this.clients = clients;
        this.anonymousSearches = new RateLimiter(
                ANONYMOUS_SEARCHES, ANONYMOUS_SEARCH_WINDOW, MAX_TRACKED_ADDRESSES, Ticker.systemTicker());
        this.likes = likes;
        this.boosts = boosts;
        this.staff = staff;
        this.follows = follows;
        this.pins = pins;
        this.emojis = emojis;
        this.emojiUrls = emojiUrls;
        this.attachments = attachments;
        this.polls = polls;
        this.actors = actors;
        this.profiles = profiles;
        this.statuses = statuses;
        this.instance = instance;
        this.description = description;
        this.branding = branding;
        this.contentNegotiation = contentNegotiation;
        this.registration = registration;
    }

    @GetMapping("/")
    String home(@Nullable Principal principal, Model model) {
        var descriptionHtml = description.get().html();
        var site = branding.current();
        var metaDescription = InstanceDescription.shortText(descriptionHtml);
        // Only the front page describes the server, so link previews of other pages don't show its description.
        model.addAttribute("metaDescription", metaDescription.isEmpty() ? null : metaDescription);
        model.addAttribute("metaImage", site.thumbnailUrl());
        model.addAttribute("descriptionHtml", descriptionHtml);
        model.addAttribute("userCount", actors.countLocal());
        model.addAttribute("statusCount", statuses.countLocal());
        model.addAttribute("showAdmin", viewer(principal).filter(id -> staff.roleOf(id).isStaff()).isPresent());
        model.addAttribute("registrationEnabled", registration.acceptsUninvited());
        model.addAttribute("directoryShown", profiles.directoryShown());
        model.addAttribute("statuses", views(timelines.publicTimeline(StatusOrigin.LOCAL, firstPage(null), false, ANONYMOUS)));
        return "home";
    }

    @GetMapping(value = "/search", produces = MediaType.TEXT_HTML_VALUE)
    String search(
            @RequestParam(defaultValue = "") String q,
            @RequestParam(defaultValue = "") String type,
            @RequestParam(defaultValue = "0") String offset,
            @RequestParam(name = "max_id", required = false) @Nullable String maxId,
            @Nullable Principal principal,
            Model model,
            HttpServletRequest request,
            HttpServletResponse response) {
        var viewer = viewer(principal);
        var query = q.strip();
        var tab = switch (type) {
            case "statuses", "accounts", "hashtags" -> type;
            case "" -> viewer.isPresent() ? "statuses" : "accounts";
            default -> throw notFound();
        };
        model.addAttribute("query", query);
        model.addAttribute("type", tab);
        if (query.isEmpty()) {
            return "search";
        }
        if (viewer.isEmpty()) {
            var key = clients.keyFor(request);
            if (anonymousSearches.tryAcquire(key).isEmpty()) {
                response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
                response.setHeader(HttpHeaders.RETRY_AFTER,
                        RateLimiter.retryAfterSeconds(anonymousSearches.timeUntilReset(key)));
                model.addAttribute("searchError", "Too many searches. Wait a few minutes, or log in, then try again.");
                return "search";
            }
        }
        var skippedMatches = parseOffset(offset);

        switch (tab) {
            case "statuses" -> {
                if (viewer.isPresent()) {
                    var cursor = maxId == null ? null : Ids.parse(maxId).orElseThrow(PagesController::notFound);
                    var found = searchPosts(query, viewer.get(), cursor);
                    var shown = found.stream().limit(PAGE_SIZE).toList();
                    model.addAttribute("statuses", threadViews(shown, viewer));
                    if (found.size() > PAGE_SIZE) {
                        model.addAttribute("olderThan", shown.getLast().id());
                    }
                }
            }
            case "accounts" -> {
                var skipped = Math.min(skippedMatches, AccountFilter.MAX_LIMIT);
                var found = accountSearch.find(query, viewer, false, false, PAGE_SIZE + 1, skipped);
                var shown = found.stream().limit(PAGE_SIZE).toList();
                var profilesById = profiles.findAll(shown.stream().map(Actor::id).toList());
                model.addAttribute("accounts", shown.stream().map(actor -> new SearchAccount(
                        AuthorView.of(actor).withProfile(profilesById.getOrDefault(actor.id(), Profile.EMPTY), instance),
                        address(actor), profileUrl(actor))).toList());
                if (found.size() > PAGE_SIZE) {
                    model.addAttribute("nextOffset", skipped + PAGE_SIZE);
                }
            }
            case "hashtags" -> {
                var skipped = Math.min(skippedMatches, MAX_TAG_SEARCH_RESULTS);
                var limit = Math.min(PAGE_SIZE + 1, MAX_TAG_SEARCH_RESULTS - skipped);
                var found = Hashtags.parse(query)
                        .map(tag -> statusSearch.searchTags(tag, limit, skipped)).orElse(List.of());
                model.addAttribute("tags", found.stream().limit(PAGE_SIZE).toList());
                if (found.size() > PAGE_SIZE) {
                    model.addAttribute("nextOffset", skipped + PAGE_SIZE);
                }
            }
        }
        return "search";
    }

    /**
     * A malformed offset gets 404, as a malformed {@code max_id} does, rather than a type mismatch's 400.
     */
    private static int parseOffset(String offset) {
        try {
            return Math.max(Integer.parseInt(offset), 0);
        } catch (NumberFormatException e) {
            throw notFound();
        }
    }

    private List<Status> searchPosts(String query, UUID viewer, @Nullable UUID cursor) {
        if (AccountSearch.isUrl(query)) {
            return cursor == null ? statuses.findStoredByUrl(query)
                    .filter(status -> statuses.isVisible(status, Optional.of(viewer))).stream().toList() : List.of();
        }
        if (AccountSearch.isAddress(query)) {
            return List.of();
        }
        return statusSearch.search(viewer, query, Optional.empty(), new IdPage(PAGE_SIZE + 1, cursor, null, null), 0);
    }

    record SearchAccount(AuthorView author, String address, String url) {
    }

    /**
     * This shares its URL with the actor document. It must not declare what it produces: requests that accept anything
     * would then match both mappings equally, which Spring rejects as ambiguous. Without it, only requests that ask for
     * an ActivityPub type get the actor document, and {@link #requireHtmlAccepted} rejects the rest.
     */
    @GetMapping("/users/{username}")
    String profile(
            @PathVariable String username,
            @RequestParam(name = "max_id", required = false) @Nullable String maxId,
            @Nullable Principal principal,
            Model model,
            HttpServletRequest request) throws HttpMediaTypeNotAcceptableException {
        return profile(ProfileTab.POSTS, username, maxId, principal, model, request);
    }

    @GetMapping("/users/{username}/with_replies")
    String profileWithReplies(
            @PathVariable String username,
            @RequestParam(name = "max_id", required = false) @Nullable String maxId,
            @Nullable Principal principal,
            Model model,
            HttpServletRequest request) throws HttpMediaTypeNotAcceptableException {
        return profile(ProfileTab.WITH_REPLIES, username, maxId, principal, model, request);
    }

    @GetMapping("/users/{username}/media")
    String profileMedia(
            @PathVariable String username,
            @RequestParam(name = "max_id", required = false) @Nullable String maxId,
            @Nullable Principal principal,
            Model model,
            HttpServletRequest request) throws HttpMediaTypeNotAcceptableException {
        return profile(ProfileTab.MEDIA, username, maxId, principal, model, request);
    }

    private String profile(
            ProfileTab tab, String username, @Nullable String maxId, @Nullable Principal principal, Model model,
            HttpServletRequest request)
            throws HttpMediaTypeNotAcceptableException {
        requireHtmlAccepted(request);
        var actor = actors.findLocalByUsername(username).orElseThrow(PagesController::notFound);
        var page = firstPage(maxId == null ? null : Ids.parse(maxId).orElseThrow(PagesController::notFound));
        var found = statuses.findByAccount(actor.id(), ANONYMOUS, tab.excludeReplies, false, tab.onlyMedia,
                Optional.empty(), page);

        var profile = profiles.find(actor.id());
        model.addAttribute("actor", actor);
        model.addAttribute("tab", tab);
        // Readers find the feeds from the page's address, which is what people copy.
        model.addAttribute("feedPath", "/users/" + actor.username());
        model.addAttribute("postCount", statuses.countVisibleToAnyone(actor.id()));
        model.addAttribute("followingCount", follows.countFollowing(actor.id()));
        model.addAttribute("followerCount", follows.countFollowers(actor.id()));
        model.addAttribute("follow", FollowControls.of(viewer(principal), actor, follows));
        model.addAttribute("profile", profile);
        var profileEmojis = emojiUrls.in(profile.texts());
        model.addAttribute("bio", EmojiHtml.render(profile.noteHtml(instance.baseUrl()), profileEmojis));
        model.addAttribute("fields", profile.fields().stream().map(field -> new FieldView(
                EmojiHtml.renderText(field.name(), profileEmojis),
                EmojiHtml.render(field.valueHtml(), profileEmojis),
                field.verifiedAt() != null)).toList());
        model.addAttribute("name", profile.displayName().isEmpty() ? "@" + actor.username() : profile.displayName());
        model.addAttribute("avatar", profile.avatar() == null ? null : profile.avatar().url(instance, false));
        model.addAttribute("header", profile.header() == null ? null : profile.header().url(instance, false));
        model.addAttribute("background",
                profile.background() == null ? null : profile.background().url(instance, false));
        model.addAttribute("bot", profile.bot());
        model.addAttribute("cat", profile.cat());
        var badge = roleBadges.shownAmong(List.of(actor.id())).get(actor.id());
        model.addAttribute("roleBadge", badge == null ? null : badge == Role.ADMIN ? "Admin" : "Moderator");
        model.addAttribute("joined", JOINED.format(LocalDate.ofInstant(actor.createdAt(), ZoneOffset.UTC)));
        // Above the first page only, and still in their place below, as on Mastodon.
        model.addAttribute("pinned", maxId == null && tab == ProfileTab.POSTS
                ? profileViews(pins.findPinned(actor.id(), ANONYMOUS), actor) : List.of());
        model.addAttribute("statuses", profileViews(found, actor));
        // Only a full page can have older statuses after it.
        model.addAttribute("olderThan", found.size() == page.limit() ? found.getLast().id() : null);
        return "profile";
    }

    /**
     * This shares its URL with the status's ActivityPub object, so like {@link #profile} it must not declare what it
     * produces.
     */
    @GetMapping("/users/{username}/statuses/{id}")
    String status(
            @PathVariable String username,
            @PathVariable String id,
            @Nullable Principal principal,
            Model model,
            HttpServletRequest request) throws HttpMediaTypeNotAcceptableException {
        requireHtmlAccepted(request);
        var viewer = viewer(principal);
        var found = Ids.parse(id).flatMap(statusId -> statuses.findVisible(statusId, viewer));
        var boost = found.filter(Status::isReblog);
        if (boost.isPresent()) {
            // A boost has no page of its own, so its link leads to what it boosts, as on Mastodon.
            return boost.filter(status -> actors.findLocalById(status.actorId())
                            .filter(booster -> booster.username().equalsIgnoreCase(username)).isPresent())
                    .flatMap(status -> statuses.findVisible(Objects.requireNonNull(status.reblogOfId()), viewer))
                    .map(original -> "redirect:" + original.link())
                    .orElseThrow(PagesController::notFound);
        }
        var status = found
                // Otherwise any account's URL could show this status.
                .filter(shown -> actors.findLocalById(shown.actorId())
                        .filter(author -> author.username().equalsIgnoreCase(username)).isPresent())
                .orElseThrow(PagesController::notFound);
        var background = profiles.find(status.actorId()).background();
        var context = statuses.findContext(status.id(), viewer).orElseThrow(PagesController::notFound);
        var shown = threadViews(
                Stream.of(context.ancestors(), List.of(status), context.descendants()).flatMap(List::stream).toList(),
                viewer);
        var main = shown.stream().filter(view -> view.status().id().equals(status.id())).findFirst()
                .orElseThrow(PagesController::notFound);
        var mainAt = shown.indexOf(main);
        var parentAuthorIds = shown.stream()
                .map(view -> view.status().inReplyToAccountId())
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        // The thread already leaves out the statuses of accounts the viewer hid, so their names aren't shown either.
        Set<UUID> hiddenParentAuthors = viewer.isEmpty() ? Set.of() : blocks.hiddenFrom(viewer.get(), parentAuthorIds);
        var parentAuthors = actors.findByIds(parentAuthorIds).stream()
                .filter(Actor::isActive)
                .filter(actor -> !hiddenParentAuthors.contains(actor.id()))
                .collect(Collectors.toMap(Actor::id, Function.identity()));

        model.addAttribute("view", main);
        model.addAttribute("background", background == null ? null : background.url(instance, false));
        model.addAttribute("thread", placed(shown.subList(0, mainAt + 1), null, status.id(), parentAuthors));
        model.addAttribute("replyChains", replyChains(shown.subList(mainAt + 1, shown.size())).stream()
                .map(chain -> placed(chain, status.id(), status.id(), parentAuthors))
                .toList());
        return "status";
    }

    /**
     * Places each of a run of statuses drawn one below another on the same panel.
     *
     * @param firstParent the status that the run's first card is drawn below, or null if it's drawn below none
     */
    private List<ThreadPost> placed(
            List<StatusView> run, @Nullable UUID firstParent, UUID mainId, Map<UUID, Actor> parentAuthors) {
        var placed = new ArrayList<ThreadPost>();
        for (var i = 0; i < run.size(); i++) {
            var status = run.get(i).status();
            var above = i == 0 ? firstParent : run.get(i - 1).status().id();
            // A reply whose parent was deleted has no parent ID, but still replies to something that isn't shown.
            var elsewhere = status.reply() && !Objects.equals(status.inReplyToId(), above);
            var parentAuthor = elsewhere && status.inReplyToAccountId() != null
                    ? parentAuthors.get(status.inReplyToAccountId())
                    : null;
            var continues = i + 1 < run.size() && status.id().equals(run.get(i + 1).status().inReplyToId());
            placed.add(new ThreadPost(run.get(i), new ThreadPlace(
                    status.id().equals(mainId),
                    elsewhere,
                    parentAuthor == null ? null : address(parentAuthor),
                    parentAuthor == null ? null : profileUrl(parentAuthor),
                    continues)));
        }
        return placed;
    }

    private String address(Actor actor) {
        return actors.isLocal(actor) ? "@" + actor.username() : "@" + actor.address();
    }

    private String profileUrl(Actor actor) {
        return actors.isLocal(actor) ? "/users/" + actor.username() : actor.uri().toString();
    }

    /**
     * A status on a status's page, and how it joins the ones around it.
     */
    record ThreadPost(StatusView view, ThreadPlace place) {
    }

    /**
     * Splits replies, listed depth first, into runs in which each replies to the one before it, so that a conversation
     * reads as one connected thread, as on Twitter.
     */
    private static List<List<StatusView>> replyChains(List<StatusView> replies) {
        var chains = new ArrayList<List<StatusView>>();
        for (var reply : replies) {
            if (!chains.isEmpty()
                    && chains.getLast().getLast().status().id().equals(reply.status().inReplyToId())) {
                chains.getLast().add(reply);
            } else {
                chains.add(new ArrayList<>(List.of(reply)));
            }
        }
        return chains;
    }

    /**
     * Where hashtags link to, here and on other servers, which is why this is a page for people rather than an ActivityPub
     * collection. It lists public statuses from any server, as Mastodon's does.
     */
    @GetMapping("/tags/{name}")
    String tag(
            @PathVariable String name,
            @RequestParam(name = "max_id", required = false) @Nullable String maxId,
            Model model,
            HttpServletRequest request) throws HttpMediaTypeNotAcceptableException {
        requireHtmlAccepted(request);
        var tag = Hashtags.parse(name).orElseThrow(PagesController::notFound);
        var page = firstPage(maxId == null ? null : Ids.parse(maxId).orElseThrow(PagesController::notFound));
        var found = timelines.tagTimeline(TagFilter.of(tag), StatusOrigin.ANY, page, false, ANONYMOUS);

        model.addAttribute("tag", tag);
        model.addAttribute("statuses", profileViews(found, null));
        model.addAttribute("olderThan", found.size() == page.limit() ? found.getLast().id() : null);
        return "tag";
    }

    @GetMapping({"/users/{username}/statuses/{id}/likes", "/users/{username}/statuses/{id}/shares",
            "/users/{username}/statuses/{id}/context"})
    String collection(
            @PathVariable String username, @PathVariable String id, @Nullable Principal principal, HttpServletRequest request)
            throws HttpMediaTypeNotAcceptableException {
        requireHtmlAccepted(request);
        var author = actors.findAnyLocalByUsername(username).filter(actor -> !actor.isDeleted())
                .orElseThrow(PagesController::notFound);
        if (author.isSuspended()) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        var found = Ids.parse(id).flatMap(statusId -> statuses.findVisible(statusId, viewer(principal)))
                .filter(status -> !status.isReblog() && status.actorId().equals(author.id()))
                .orElseThrow(PagesController::notFound);
        return "redirect:" + found.uri();
    }

    /**
     * A client that can't read HTML, such as one that only asks for {@code application/json}, should get an error it can
     * understand rather than a page it fails to parse.
     */
    private void requireHtmlAccepted(HttpServletRequest request) throws HttpMediaTypeNotAcceptableException {
        var accepted = contentNegotiation.resolveMediaTypes(new ServletWebRequest(request));
        if (accepted.stream().noneMatch(MediaType.TEXT_HTML::isCompatibleWith)) {
            throw new HttpMediaTypeNotAcceptableException(List.of(MediaType.TEXT_HTML));
        }
    }

    /**
     * A thread's statuses, which can be from any server. Leaves out those whose author can't be shown, as {@link #views}
     * does.
     */
    private List<StatusView> threadViews(List<Status> found, Optional<UUID> viewer) {
        var authors = activeAuthors(found);
        return found.stream()
                .flatMap(status -> Stream.ofNullable(authors.get(status.actorId()))
                        .map(author -> StatusView.of(status, author, actors.isLocal(author))))
                .collect(Collectors.collectingAndThen(Collectors.toList(), views -> detailed(views, viewer)));
    }

    private Map<UUID, Actor> activeAuthors(Collection<Status> found) {
        return actors.findByIds(found.stream().map(Status::actorId).collect(Collectors.toSet())).stream()
                .filter(Actor::isActive)
                .collect(Collectors.toMap(Actor::id, Function.identity()));
    }

    /**
     * Adds everything {@link #withAttachments} does, and the status each quotes. A quote is only shown once its author has
     * approved it, and not when the viewer can't see the quoted status, or has blocked or muted its author. A quoted
     * status doesn't show what it quotes in turn, as on Mastodon, so that quotes don't nest.
     */
    private List<StatusView> detailed(List<StatusView> views, Optional<UUID> viewer) {
        var withDetails = withAttachments(views);
        var rows = quotes.findAll(withDetails.stream().map(view -> view.status().id()).distinct().toList());
        var quotedIds = rows.values().stream()
                .filter(row -> row.state() == QuoteState.ACCEPTED)
                .map(StatusQuote::quotedStatusId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (quotedIds.isEmpty()) {
            return withDetails;
        }
        var quoted = viewer.isPresent()
                ? statuses.findVisible(quotedIds, viewer.get())
                : statuses.findVisibleToAnyone(quotedIds);
        var authors = activeAuthors(quoted);
        Set<UUID> hidden = viewer.isEmpty() ? Set.of() : blocks.hiddenFrom(viewer.get(), authors.keySet());
        var quotedViews = withAttachments(quoted.stream()
                .filter(status -> !hidden.contains(status.actorId()))
                .flatMap(status -> Stream.ofNullable(authors.get(status.actorId()))
                        .map(author -> StatusView.of(status, author, actors.isLocal(author))))
                .toList()).stream()
                .collect(Collectors.toMap(view -> view.status().id(), Function.identity()));
        return withDetails.stream()
                .map(view -> Optional.ofNullable(rows.get(view.status().id()))
                        .filter(row -> row.state() == QuoteState.ACCEPTED)
                        .map(StatusQuote::quotedStatusId)
                        .map(quotedViews::get)
                        .map(view::withQuote)
                        .orElse(view))
                .toList();
    }

    /**
     * One lookup for every status on a page, for each of its attachments, polls, emoji, authors' profiles, and counts.
     */
    private List<StatusView> withAttachments(List<StatusView> views) {
        var ids = views.stream().map(view -> view.status().id()).distinct().toList();
        var found = attachments.findByStatuses(ids);
        var foundPolls = polls.findAll(ids, Optional.empty());
        var foundEmojis = emojis.findForStatuses(ids);
        var authorIds = views.stream().map(view -> view.status().actorId()).collect(Collectors.toSet());
        var foundProfiles = profiles.findAll(authorIds);
        var likeStats = likes.stats(ids, ANONYMOUS);
        var boostStats = boosts.stats(ids, ANONYMOUS);
        var now = Instant.now();
        return views.stream()
                .map(view -> view.withAuthor(view.author().withProfile(
                        foundProfiles.getOrDefault(view.status().actorId(), Profile.EMPTY), instance)))
                .map(view -> view.withCounts(
                        Optional.ofNullable(boostStats.get(view.status().id())).map(BoostStats::count).orElse(0L),
                        Optional.ofNullable(likeStats.get(view.status().id())).map(LikeStats::count).orElse(0L)))
                .map(view -> view.withEmojis(foundEmojis.getOrDefault(view.status().id(), List.of()).stream()
                        .collect(Collectors.toMap(CustomEmoji::shortcode, emoji -> emoji.url(instance).toString(),
                                (first, second) -> first))))
                .map(view -> view.withAttachments(found.getOrDefault(view.status().id(), List.of()).stream()
                        .map(attachment -> AttachmentView.of(attachment, instance))
                        .toList()))
                .map(view -> Optional.ofNullable(foundPolls.get(view.status().id()))
                        .map(poll -> view.withPoll(PollView.of(poll, now)))
                        .orElse(view))
                .toList();
    }

    /**
     * Shows each boost as the status it boosts. Statuses and boosted statuses can be from another server. A boost whose
     * status can't be shown is left out.
     *
     * @param owner the local account whose statuses these are, or null to look up each booster
     */
    private List<StatusView> profileViews(List<Status> found, @Nullable Actor owner) {
        var originals = statuses.findVisibleToAnyone(found.stream()
                        .filter(Status::isReblog).map(Status::reblogOfId).toList()).stream()
                .collect(Collectors.toMap(Status::id, Function.identity()));
        var actorIds = found.stream().map(Status::actorId).collect(Collectors.toCollection(HashSet::new));
        originals.values().forEach(original -> actorIds.add(original.actorId()));
        var authors = actors.findByIds(actorIds).stream()
                .filter(Actor::isActive)
                .collect(Collectors.toMap(Actor::id, Function.identity()));
        return found.stream()
                .flatMap(status -> {
                    var shown = status.isReblog() ? originals.get(status.reblogOfId()) : status;
                    if (shown == null) {
                        return Stream.empty();
                    }
                    var author = authors.get(shown.actorId());
                    var booster = owner != null ? owner : authors.get(status.actorId());
                    if (author == null || booster == null) {
                        return Stream.empty();
                    }
                    return Stream.of(status.isReblog()
                            ? StatusView.boosted(shown, author, actors.isLocal(author), booster)
                            : StatusView.of(status, author, actors.isLocal(author)));
                })
                .collect(Collectors.collectingAndThen(Collectors.toList(), views -> detailed(views, ANONYMOUS)));
    }

    /**
     * Leaves out statuses whose author can't be loaded, such as when the account was deleted after the statuses were read,
     * so that one of them doesn't fail the whole page.
     */
    private List<StatusView> views(List<Status> found) {
        var actorIds = found.stream().map(Status::actorId).collect(Collectors.toSet());
        var authors = actors.findLocalByIds(actorIds).stream()
                .collect(Collectors.toMap(Actor::id, Function.identity()));
        return found.stream()
                .flatMap(status -> Stream.ofNullable(authors.get(status.actorId()))
                        .map(author -> StatusView.from(status, author)))
                .collect(Collectors.collectingAndThen(Collectors.toList(), views -> detailed(views, ANONYMOUS)));
    }

    /**
     * A profile field, as HTML that's safe to show.
     */
    record FieldView(String name, String value, boolean verified) {
    }

    /**
     * What the status cards hide until they're opened, for every page here.
     */
    @ModelAttribute("reading")
    Reading reading(@Nullable Principal principal) {
        return viewer(principal).map(readingPreferences::find).orElse(Reading.DEFAULTS);
    }

    /**
     * The logged-in account, whose name is its actor ID. A session that outlived its account has already been ended by the
     * time this runs.
     */
    private static Optional<UUID> viewer(@Nullable Principal principal) {
        return Optional.ofNullable(principal).map(Principal::getName).flatMap(Ids::parse);
    }

    private static IdPage firstPage(@Nullable UUID maxId) {
        return new IdPage(PAGE_SIZE, maxId, null, null);
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND);
    }
}
