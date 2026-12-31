package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.auth.TokenPrincipal;
import dev.biribiri.elysium.content.PostFilter;
import dev.biribiri.elysium.content.Status;
import dev.biribiri.elysium.content.TagFilter;
import dev.biribiri.elysium.text.Hashtags;
import dev.biribiri.elysium.timeline.TimelineService;
import io.swagger.v3.oas.annotations.ExternalDocumentation;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Mastodon's timelines: the home, list, direct, public, hashtag, and link feeds. The bubble timeline is Akkoma's.
 */
@RestController
@RequestMapping("/api/v1/timelines")
@Tag(name = "Timelines", description = "Reading feeds of statuses.",
        externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "timelines/"))
public class TimelinesController {

    private static final String PUBLIC_PATH = "/api/v1/timelines/public";
    private static final String BUBBLE_PATH = "/api/v1/timelines/bubble";
    private static final String HOME_PATH = "/api/v1/timelines/home";
    private static final String TAG_PATH = "/api/v1/timelines/tag/";
    private static final String LINK_PATH = "/api/v1/timelines/link";
    private static final String LIST_PATH = "/api/v1/timelines/list/";
    private static final String DIRECT_PATH = "/api/v1/timelines/direct";

    /**
     * How many tags each of {@code any[]}, {@code all[]} and {@code none[]} can name, as on Mastodon, which ignores the
     * rest.
     */
    private static final int TAGS_PER_MODE = 4;

    private final TimelineService timelines;
    private final StatusResponses responses;

    TimelinesController(TimelineService timelines, StatusResponses responses) {
        this.timelines = timelines;
        this.responses = responses;
    }

    @GetMapping("/home")
    @PreAuthorize("hasAuthority('SCOPE_read:statuses')")
    @Operation(
            operationId = "getHomeTimeline",
            summary = "View statuses from followed accounts",
            description = """
                    The timeline reads stored statuses on each request and never returns `206`. A newly followed \
                    account's eligible statuses appear immediately, including older ones already stored here. \
                    Followed accounts' replies with missing parents are omitted because the recipient is unknown.

                    Every boost from a followed account appears, including boosts of statuses already in the timeline. \
                    `local` has no effect.

                    Lists all of the user's own statuses, visible statuses of accounts they follow, and direct \
                    statuses from followed accounts that address the user. A followed account's reply is only \
                    listed when it's to its author, to the user, or to an account they follow. Statuses by members \
                    of the user's exclusive lists are excluded, other than the user's own, unless a followed tag \
                    adds them.

                    Followed hashtags add public statuses with them, replies included, from accounts the user \
                    doesn't follow too, but not boosts, unlisted statuses, or anything from accounts the user has \
                    blocked or muted, or whose server they've blocked.

                    """ + ApiDocs.NEEDS_USER,
            externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "timelines/#home"),
            parameters = {
                    @Parameter(name = "limit", description = "Maximum number of results. Values outside 1 to "
                            + PageLimits.MAX_STATUSES + " are clamped to them.",
                            schema = @Schema(type = "integer", defaultValue = "" + PageLimits.STATUSES)),
                    @Parameter(name = "local", description = "Has no effect. Mastodon has deprecated it.")
            },
            responses = {
                    @ApiResponse(responseCode = "200", description = "The statuses, newest first."),
                    @ApiResponse(responseCode = "422", description = "The token does not identify a user.")
            })
    public ResponseEntity<List<StatusResponse>> homeTimeline(
            @AuthenticationPrincipal TokenPrincipal token,
            @RequestParam(required = false) String limit,
            @RequestParam(name = "max_id", required = false) String maxId,
            @RequestParam(name = "since_id", required = false) String sinceId,
            @RequestParam(name = "min_id", required = false) String minId,
            @RequestParam(required = false) String local) {
        var viewer = token.actorId().orElseThrow(InvalidRequestException::requiresUser);
        var page = RequestParameters.page(limit, maxId, sinceId, minId);
        return responses.page(HOME_PATH, Map.of(), page, timelines.homeTimeline(viewer, page), Optional.of(viewer),
                Optional.of(PostFilter.Context.HOME));
    }

    @GetMapping("/direct")
    @PreAuthorize("hasAuthority('SCOPE_read:statuses')")
    @Operation(
            operationId = "getDirectTimeline",
            summary = "View direct statuses",
            description = """
                    Mastodon removed this in 3.0 in favour of conversations, but Pleroma still has it, and clients \
                    such as pleroma-fe use it to show direct messages.

                    Lists the direct statuses the user wrote or is mentioned in, from accounts they don't follow too, \
                    but not from accounts they have blocked or muted, or whose server they've blocked. Filters don't \
                    apply, as with conversations. Pleroma's extra parameters aren't supported.

                    """ + ApiDocs.NEEDS_USER,
            externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "timelines/#direct"),
            parameters = @Parameter(name = "limit", description = "Maximum number of results. Values outside 1 to "
                    + PageLimits.MAX_STATUSES + " are clamped to them.",
                    schema = @Schema(type = "integer", defaultValue = "" + PageLimits.STATUSES)),
            responses = {
                    @ApiResponse(responseCode = "200", description = "The statuses, newest first."),
                    @ApiResponse(responseCode = "422", description = "The token does not identify a user.")
            })
    public ResponseEntity<List<StatusResponse>> directTimeline(
            @AuthenticationPrincipal TokenPrincipal token,
            @RequestParam(required = false) String limit,
            @RequestParam(name = "max_id", required = false) String maxId,
            @RequestParam(name = "since_id", required = false) String sinceId,
            @RequestParam(name = "min_id", required = false) String minId) {
        var viewer = token.actorId().orElseThrow(InvalidRequestException::requiresUser);
        var page = RequestParameters.page(limit, maxId, sinceId, minId);
        return responses.page(DIRECT_PATH, Map.of(), page, timelines.directTimeline(viewer, page), Optional.of(viewer),
                Optional.empty());
    }

    @GetMapping("/list/{listId}")
    @PreAuthorize("hasAuthority('SCOPE_read:lists')")
    @Operation(
            operationId = "getListTimeline",
            summary = "View statuses from a list's members",
            description = """
                    Lists what the home timeline would of the members' statuses and boosts, apart from direct \
                    statuses, as on Mastodon. A member's reply to themselves or to the user is always listed, and \
                    other replies by `replies_policy`: to anyone the user follows for `followed`, to another member \
                    for `list`, and none for `none`. Members whose follow request is still waiting aren't listed. \
                    Filters for `home` apply, as on Mastodon.

                    Differences from Mastodon: the timeline is read from the statuses stored here each time, as the \
                    home timeline is, so a newly added member's older statuses show immediately.

                    """ + ApiDocs.NEEDS_USER,
            externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "timelines/#list"),
            parameters = {
                    @Parameter(name = "listId", description = ApiDocs.ID),
                    @Parameter(name = "limit", description = "Maximum number of results. Values outside 1 to "
                            + PageLimits.MAX_STATUSES + " are clamped to them.",
                            schema = @Schema(type = "integer", defaultValue = "" + PageLimits.STATUSES))
            },
            responses = {
                    @ApiResponse(responseCode = "200", description = "The statuses, newest first."),
                    @ApiResponse(responseCode = "404", description = ApiDocs.NOT_FOUND),
                    @ApiResponse(responseCode = "422", description = "The token does not identify a user.")
            })
    public ResponseEntity<List<StatusResponse>> listTimeline(
            @AuthenticationPrincipal TokenPrincipal token,
            @PathVariable String listId,
            @RequestParam(required = false) String limit,
            @RequestParam(name = "max_id", required = false) String maxId,
            @RequestParam(name = "since_id", required = false) String sinceId,
            @RequestParam(name = "min_id", required = false) String minId) {
        var viewer = token.actorId().orElseThrow(InvalidRequestException::requiresUser);
        var id = RequestParameters.uuid(listId).orElseThrow(RecordNotFoundException::new);
        var page = RequestParameters.page(limit, maxId, sinceId, minId);
        var found = timelines.listTimeline(viewer, id, page).orElseThrow(RecordNotFoundException::new);
        return responses.page(LIST_PATH + id, Map.of(), page, found, Optional.of(viewer),
                Optional.of(PostFilter.Context.HOME));
    }

    @GetMapping("/public")
    @PreAuthorize("isAnonymous() or hasAuthority('SCOPE_read:statuses')")
    @Operation(
            operationId = "getPublicTimeline",
            summary = "View public statuses",
            description = """
                    Differences from Mastodon: statuses from other servers are only stored when they're sent here, \
                    which is when a local account follows their author or is addressed.

                    Only public statuses are listed, and not ones from suspended accounts. With a user token, ones \
                    from accounts the user has blocked, muted, or blocked the server of, or that block the user, \
                    are excluded too.""",
            externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "timelines/#public"),
            parameters = {
                    @Parameter(name = "limit", description = "Maximum number of results. Values outside 1 to "
                            + PageLimits.MAX_STATUSES + " are clamped to them.",
                            schema = @Schema(type = "integer", defaultValue = "" + PageLimits.STATUSES)),
                    @Parameter(name = "local", description = "Only list statuses from this server. " + ApiDocs.FLAG),
                    @Parameter(name = "remote", description = "Only list statuses from other servers. Ignored if "
                            + "`local` is true. " + ApiDocs.FLAG),
                    @Parameter(name = "only_media", description = "Only list statuses with media. " + ApiDocs.FLAG)
            },
            responses = {
                    @ApiResponse(responseCode = "200", description = "The statuses, newest first.")
            })
    public ResponseEntity<List<StatusResponse>> publicTimeline(
            @AuthenticationPrincipal @Nullable TokenPrincipal token,
            @RequestParam(required = false) String limit,
            @RequestParam(name = "max_id", required = false) String maxId,
            @RequestParam(name = "since_id", required = false) String sinceId,
            @RequestParam(name = "min_id", required = false) String minId,
            @RequestParam(required = false) String local,
            @RequestParam(required = false) String remote,
            @RequestParam(name = "only_media", required = false) String onlyMedia) {
        var page = RequestParameters.page(limit, maxId, sinceId, minId);
        var origin = RequestParameters.origin(local, remote);
        List<Status> found = timelines.publicTimeline(
                origin, page, RequestParameters.flag(onlyMedia), RequestParameters.viewer(token));

        var filters = new LinkedHashMap<String, String>();
        RequestParameters.putOrigin(filters, origin);
        if (RequestParameters.flag(onlyMedia)) {
            filters.put("only_media", "true");
        }
        return responses.page(PUBLIC_PATH, filters, page, found, RequestParameters.viewer(token),
                Optional.of(PostFilter.Context.PUBLIC));
    }

    @GetMapping("/bubble")
    @PreAuthorize("isAnonymous() or hasAuthority('SCOPE_read:statuses')")
    @Operation(
            operationId = "getBubbleTimeline",
            summary = "View public statuses from this server and related ones",
            description = """
                    Akkoma's bubble timeline: what the public timeline would list, but only from this server and the \
                    servers admins have chosen on the `/admin/bubble` page. NodeInfo's \
                    `metadata.localBubbleInstances` lists those servers. While there are none, this only has this \
                    server's statuses, and `bubble_timeline` is missing from `metadata.features`.

                    Differences from Akkoma: replies to other accounts are left out, as in the public timeline, and \
                    `remote`, `with_muted`, and `reply_visibility` have no effect. No token is required. Accounts \
                    are matched by the domain in their address as well as their server's.

                    There's no stream for this timeline, as on Akkoma.""",
            externalDocs = @ExternalDocumentation(
                    url = "https://docs.akkoma.dev/stable/development/API/akkoma_api/#apiv1timelinesbubble"),
            parameters = {
                    @Parameter(name = "limit", description = "Maximum number of results. Values outside 1 to "
                            + PageLimits.MAX_STATUSES + " are clamped to them.",
                            schema = @Schema(type = "integer", defaultValue = "" + PageLimits.STATUSES)),
                    @Parameter(name = "only_media", description = "Only list statuses with media. " + ApiDocs.FLAG)
            },
            responses = {
                    @ApiResponse(responseCode = "200", description = "The statuses, newest first.")
            })
    public ResponseEntity<List<StatusResponse>> bubbleTimeline(
            @AuthenticationPrincipal @Nullable TokenPrincipal token,
            @RequestParam(required = false) String limit,
            @RequestParam(name = "max_id", required = false) String maxId,
            @RequestParam(name = "since_id", required = false) String sinceId,
            @RequestParam(name = "min_id", required = false) String minId,
            @RequestParam(name = "only_media", required = false) String onlyMedia) {
        var page = RequestParameters.page(limit, maxId, sinceId, minId);
        var media = RequestParameters.flag(onlyMedia);
        var viewer = RequestParameters.viewer(token);
        return responses.page(BUBBLE_PATH, media ? Map.of("only_media", "true") : Map.of(), page,
                timelines.bubbleTimeline(page, media, viewer), viewer, Optional.of(PostFilter.Context.PUBLIC));
    }

    /**
     * Mastodon answers a name that isn't a tag with an empty list rather than a 404, and so does this. A name in
     * {@code all[]} that isn't a tag can't match anything, so it empties the list, while one in {@code any[]} or
     * {@code none[]} is ignored.
     */
    @GetMapping("/tag/{hashtag}")
    @PreAuthorize("isAnonymous() or hasAuthority('SCOPE_read:statuses')")
    @Operation(
            operationId = "getTagTimeline",
            summary = "View public statuses with a hashtag",
            description = """
                    Differences from Mastodon: statuses from other servers are only stored when they're sent here, \
                    which is when a local account follows their author or is addressed, and their hashtags are only \
                    those in their `tag`. Tags are \
                    matched without regard to case or Unicode composition, as Mastodon's normalized names are.

                    Only public statuses are listed, including replies, and not ones from suspended accounts, or, with \
                    a user token, from accounts the user has blocked, muted, or blocked the server of, or that block \
                    the user. A `hashtag` that isn't a valid tag name gives an empty list.""",
            externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "timelines/#tag"),
            parameters = {
                    @Parameter(name = "hashtag", description = "The tag's name, without its `#`."),
                    @Parameter(name = "limit", description = "Maximum number of results. Values outside 1 to "
                            + PageLimits.MAX_STATUSES + " are clamped to them.",
                            schema = @Schema(type = "integer", defaultValue = "" + PageLimits.STATUSES)),
                    @Parameter(name = "any[]", description = "Also list statuses with any of these tags. Only the "
                            + "first " + TAGS_PER_MODE + " count."),
                    @Parameter(name = "all[]", description = "Only list statuses that also have every one of these "
                            + "tags. Only the first " + TAGS_PER_MODE + " count."),
                    @Parameter(name = "none[]", description = "Leave out statuses with any of these tags. Only the "
                            + "first " + TAGS_PER_MODE + " count."),
                    @Parameter(name = "local", description = "Only list statuses from this server. " + ApiDocs.FLAG),
                    @Parameter(name = "remote", description = "Only list statuses from other servers. Ignored if "
                            + "`local` is true. " + ApiDocs.FLAG),
                    @Parameter(name = "only_media", description = "Only list statuses with media. " + ApiDocs.FLAG)
            },
            responses = {
                    @ApiResponse(responseCode = "200", description = "The statuses, newest first.")
            })
    public ResponseEntity<List<StatusResponse>> tagTimeline(
            @AuthenticationPrincipal @Nullable TokenPrincipal token,
            @PathVariable String hashtag,
            @RequestParam(required = false) String limit,
            @RequestParam(name = "max_id", required = false) String maxId,
            @RequestParam(name = "since_id", required = false) String sinceId,
            @RequestParam(name = "min_id", required = false) String minId,
            @RequestParam(name = "any[]", required = false) List<String> any,
            @RequestParam(name = "all[]", required = false) List<String> all,
            @RequestParam(name = "none[]", required = false) List<String> none,
            @RequestParam(required = false) String local,
            @RequestParam(required = false) String remote,
            @RequestParam(name = "only_media", required = false) String onlyMedia) {
        var page = RequestParameters.page(limit, maxId, sinceId, minId);
        var origin = RequestParameters.origin(local, remote);
        var anyNames = first(any);
        var allNames = first(all);
        var noneNames = first(none);
        var filter = TagFilter.parse(hashtag, anyNames, allNames, noneNames);
        // Without a Link header, which would have to repeat a name that may not fit in a URL.
        if (filter.isEmpty()) {
            return ResponseEntity.ok(List.of());
        }
        List<Status> found = timelines.tagTimeline(
                filter.get(), origin, page, RequestParameters.flag(onlyMedia), RequestParameters.viewer(token));

        var filters = new LinkedHashMap<String, Object>();
        for (var mode : List.of(Map.entry("any[]", anyNames), Map.entry("all[]", allNames), Map.entry("none[]", noneNames))) {
            if (!mode.getValue().isEmpty()) {
                filters.put(mode.getKey(), mode.getValue());
            }
        }
        RequestParameters.putOrigin(filters, origin);
        if (RequestParameters.flag(onlyMedia)) {
            filters.put("only_media", "true");
        }
        var path = TAG_PATH + Hashtags.parse(hashtag).orElseThrow();
        return responses.page(path, filters, page, found, RequestParameters.viewer(token),
                Optional.of(PostFilter.Context.PUBLIC));
    }

    /**
     * A missing {@code url} is a 404 like any other that isn't trending, as on Mastodon.
     */
    @GetMapping("/link")
    @PreAuthorize("isAnonymous() or hasAuthority('SCOPE_read:statuses')")
    @Operation(
            operationId = "getLinkTimeline",
            summary = "View public statuses that share a trending link",
            description = """
                    Lists public statuses with the link, including replies, from discoverable accounts. The link has \
                    to be trending, as in `GET /api/v1/trends/links`, for no user in particular. The list can be empty \
                    if none of the accounts sharing it are discoverable.

                    Statuses from limited or suspended accounts aren't listed, or, with a user token, from accounts \
                    the user has blocked, muted, or blocked the server of, or that block the user. Sensitive statuses \
                    and ones with content warnings are listed, though they don't help a link trend. Local-only \
                    statuses are only listed with a user token.

                    Differences from Mastodon: only links in a status's text count, matched without their fragment, \
                    since pages aren't fetched to find their canonical URL.""",
            externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "timelines/#link"),
            parameters = {
                    @Parameter(name = "url", description = "The link's URL. Leaving it out gets a 404.",
                            required = true),
                    @Parameter(name = "limit", description = "Maximum number of results. Values outside 1 to "
                            + PageLimits.MAX_STATUSES + " are clamped to them.",
                            schema = @Schema(type = "integer", defaultValue = "" + PageLimits.STATUSES))
            },
            responses = {
                    @ApiResponse(responseCode = "200", description = "The statuses, newest first."),
                    @ApiResponse(responseCode = "404", description = "The link isn't trending, an admin hasn't let it "
                            + "trend, or the operator has turned trends off.")
            })
    public ResponseEntity<List<StatusResponse>> linkTimeline(
            @AuthenticationPrincipal @Nullable TokenPrincipal token,
            @RequestParam(required = false) @Nullable String url,
            @RequestParam(required = false) String limit,
            @RequestParam(name = "max_id", required = false) String maxId,
            @RequestParam(name = "since_id", required = false) String sinceId,
            @RequestParam(name = "min_id", required = false) String minId) {
        var page = RequestParameters.page(limit, maxId, sinceId, minId);
        var viewer = RequestParameters.viewer(token);
        var found = Optional.ofNullable(url).flatMap(link -> timelines.linkTimeline(link, page, viewer))
                .orElseThrow(RecordNotFoundException::new);
        return responses.page(LINK_PATH, Map.of("url", found.url()), page, found.statuses(), viewer,
                Optional.of(PostFilter.Context.PUBLIC));
    }

    private static List<String> first(@Nullable List<String> names) {
        return names == null ? List.of() : names.stream().limit(TAGS_PER_MODE).toList();
    }
}
