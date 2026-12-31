package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.actor.InstanceProperties;
import dev.biribiri.elysium.auth.TokenPrincipal;
import dev.biribiri.elysium.content.Status;
import dev.biribiri.elysium.content.Trends;
import io.swagger.v3.oas.annotations.ExternalDocumentation;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * Follows Mastodon's admin API for trends: what's ranking, including what isn't allowed to trend, and deciding what may.
 * The lists work while trends are turned off, so that admins can review them first.
 */
@RestController
@RequestMapping(AdminTrendsController.PATH)
@Tag(name = "Admin: trends", description = "Reviewing trending tags, statuses, and links. Needs the token of an account whose role can do this.",
        externalDocs = @ExternalDocumentation(url = AdminTrendsController.DOCS))
public class AdminTrendsController {

    static final String PATH = "/api/v1/admin/trends";
    static final String DOCS = ApiDocs.MASTODON_DOCS + "admin/trends/";

    private static final String TAGS = "/tags";
    private static final String STATUSES = "/statuses";
    private static final String LINKS = "/links";
    private static final String LIST = """
            Ranks as the public list does, for no one in particular, and keeps what isn't allowed to trend. Pages by \
            `limit` and `offset`, as the public list does.""";
    private static final String DECIDED = """
            Applies the next time trends are listed. Without a decision, an item trends unless the operator requires \
            review.""";
    private static final String OFFSET = "Number of ranked results to skip. Negative values count as zero.";
    private static final String PAGE_LINKS = "Offset links to the next page when the query returns a full page and to "
            + "the previous page when offset is positive.";

    private final Trends trends;
    private final TagResponses tags;
    private final StatusResponses statuses;
    private final InstanceProperties instance;

    AdminTrendsController(Trends trends, TagResponses tags, StatusResponses statuses, InstanceProperties instance) {
        this.trends = trends;
        this.tags = tags;
        this.statuses = statuses;
        this.instance = instance;
    }

    @GetMapping(TAGS)
    @PreAuthorize("hasAuthority('SCOPE_admin:read') and hasAuthority('PERMISSION_MANAGE_TAXONOMIES')")
    @Operation(operationId = "listAdminTrendingTags", summary = "View trending tags, including those not allowed to trend",
            description = LIST, externalDocs = @ExternalDocumentation(url = DOCS + "#tags"),
            responses = {
                    @ApiResponse(responseCode = "200", description = "The ranked tags.",
                            headers = @Header(name = HttpHeaders.LINK, description = PAGE_LINKS)),
                    @ApiResponse(responseCode = "422", description = "The limit or offset is not a number.")
            })
    public ResponseEntity<List<AdminTagResponse>> tags(
            @Parameter(description = "Number of tags to return, clamped to 1 through 20.",
                    schema = @Schema(type = "integer", defaultValue = "" + PageLimits.TREND_TAGS_AND_LINKS))
            @RequestParam(required = false) String limit,
            @Parameter(description = OFFSET, schema = @Schema(type = "integer", defaultValue = "0"))
            @RequestParam(required = false) String offset) {
        var page = RequestParameters.offsetPage(limit, offset, PageLimits.TREND_TAGS_AND_LINKS,
                PageLimits.MAX_TREND_TAGS_AND_LINKS);
        var found = trends.tagsToReview(page.limit(), page.offset());
        return paged(TAGS, page, found.size()).body(tagResponses(found));
    }

    @GetMapping(STATUSES)
    @PreAuthorize("hasAuthority('SCOPE_admin:read') and hasAuthority('PERMISSION_MANAGE_TAXONOMIES')")
    @Operation(operationId = "listAdminTrendingStatuses",
            summary = "View trending statuses, including those not allowed to trend",
            description = LIST + " The user's post filters don't apply.",
            externalDocs = @ExternalDocumentation(url = DOCS + "#statuses"),
            responses = {
                    @ApiResponse(responseCode = "200", description = "The ranked statuses.",
                            headers = @Header(name = HttpHeaders.LINK, description = PAGE_LINKS)),
                    @ApiResponse(responseCode = "422", description = "The limit or offset is not a number.")
            })
    public ResponseEntity<List<AdminTrendStatusResponse>> statuses(
            @AuthenticationPrincipal TokenPrincipal token,
            @Parameter(description = "Number of statuses to return, clamped to 1 through 40.",
                    schema = @Schema(type = "integer", defaultValue = "" + PageLimits.STATUSES))
            @RequestParam(required = false) String limit,
            @Parameter(description = OFFSET, schema = @Schema(type = "integer", defaultValue = "0"))
            @RequestParam(required = false) String offset) {
        var page = RequestParameters.offsetPage(limit, offset, PageLimits.STATUSES, PageLimits.MAX_STATUSES);
        var found = trends.statusesToReview(page.limit(), page.offset());
        return paged(STATUSES, page, found.size()).body(statusResponses(found, token));
    }

    @GetMapping(LINKS)
    @PreAuthorize("hasAuthority('SCOPE_admin:read') and hasAuthority('PERMISSION_MANAGE_TAXONOMIES')")
    @Operation(operationId = "listAdminTrendingLinks", summary = "View trending links, including those not allowed to trend",
            description = LIST, externalDocs = @ExternalDocumentation(url = DOCS + "#links"),
            responses = {
                    @ApiResponse(responseCode = "200", description = "The ranked links.",
                            headers = @Header(name = HttpHeaders.LINK, description = PAGE_LINKS)),
                    @ApiResponse(responseCode = "422", description = "The limit or offset is not a number.")
            })
    public ResponseEntity<List<AdminTrendLinkResponse>> links(
            @Parameter(description = "Number of links to return, clamped to 1 through 20.",
                    schema = @Schema(type = "integer", defaultValue = "" + PageLimits.TREND_TAGS_AND_LINKS))
            @RequestParam(required = false) String limit,
            @Parameter(description = OFFSET, schema = @Schema(type = "integer", defaultValue = "0"))
            @RequestParam(required = false) String offset) {
        var page = RequestParameters.offsetPage(limit, offset, PageLimits.TREND_TAGS_AND_LINKS,
                PageLimits.MAX_TREND_TAGS_AND_LINKS);
        var found = trends.linksToReview(page.limit(), page.offset());
        return paged(LINKS, page, found.size()).body(found.stream().map(this::linkResponse).toList());
    }

    @PostMapping(TAGS + "/{id}/approve")
    @PreAuthorize("hasAuthority('SCOPE_admin:write') and hasAuthority('PERMISSION_MANAGE_TAXONOMIES')")
    @Operation(operationId = "approveTrendingTag", summary = "Allow a tag to trend",
            description = "The ID is the tag's name. A tag can be approved before anyone uses it. " + DECIDED,
            externalDocs = @ExternalDocumentation(url = DOCS),
            responses = {
                    @ApiResponse(responseCode = "200", description = "The tag."),
                    @ApiResponse(responseCode = "404", description = "The name isn't a tag's.")
            })
    public AdminTagResponse approveTag(@Parameter(description = "The tag's name.") @PathVariable String id) {
        return reviewTag(id, true);
    }

    @PostMapping(TAGS + "/{id}/reject")
    @PreAuthorize("hasAuthority('SCOPE_admin:write') and hasAuthority('PERMISSION_MANAGE_TAXONOMIES')")
    @Operation(operationId = "rejectTrendingTag", summary = "Keep a tag out of trends",
            description = "The ID is the tag's name. A tag can be rejected before anyone uses it. " + DECIDED,
            externalDocs = @ExternalDocumentation(url = DOCS),
            responses = {
                    @ApiResponse(responseCode = "200", description = "The tag."),
                    @ApiResponse(responseCode = "404", description = "The name isn't a tag's.")
            })
    public AdminTagResponse rejectTag(@Parameter(description = "The tag's name.") @PathVariable String id) {
        return reviewTag(id, false);
    }

    @PostMapping(STATUSES + "/{id}/approve")
    @PreAuthorize("hasAuthority('SCOPE_admin:write') and hasAuthority('PERMISSION_MANAGE_TAXONOMIES')")
    @Operation(operationId = "approveTrendingStatus", summary = "Allow a status to trend",
            description = "Only a public status that isn't a boost can be reviewed. " + DECIDED,
            externalDocs = @ExternalDocumentation(url = DOCS),
            responses = {
                    @ApiResponse(responseCode = "200", description = "The status."),
                    @ApiResponse(responseCode = "404", description = "There's no public status with that ID.")
            })
    public AdminTrendStatusResponse approveStatus(
            @AuthenticationPrincipal TokenPrincipal token,
            @Parameter(description = ApiDocs.ID) @PathVariable String id) {
        return reviewStatus(id, true, token);
    }

    @PostMapping(STATUSES + "/{id}/reject")
    @PreAuthorize("hasAuthority('SCOPE_admin:write') and hasAuthority('PERMISSION_MANAGE_TAXONOMIES')")
    @Operation(operationId = "rejectTrendingStatus", summary = "Keep a status out of trends",
            description = "Only a public status that isn't a boost can be reviewed. " + DECIDED,
            externalDocs = @ExternalDocumentation(url = DOCS),
            responses = {
                    @ApiResponse(responseCode = "200", description = "The status."),
                    @ApiResponse(responseCode = "404", description = "There's no public status with that ID.")
            })
    public AdminTrendStatusResponse rejectStatus(
            @AuthenticationPrincipal TokenPrincipal token,
            @Parameter(description = ApiDocs.ID) @PathVariable String id) {
        return reviewStatus(id, false, token);
    }

    @PostMapping(LINKS + "/{id}/approve")
    @PreAuthorize("hasAuthority('SCOPE_admin:write') and hasAuthority('PERMISSION_MANAGE_TAXONOMIES')")
    @Operation(operationId = "approveTrendingLink", summary = "Allow a link to trend",
            description = "The ID is the one the admin list gives. A link can be approved before anyone shares it. "
                    + DECIDED,
            externalDocs = @ExternalDocumentation(url = DOCS),
            responses = {
                    @ApiResponse(responseCode = "200", description = "The link."),
                    @ApiResponse(responseCode = "404", description = "The ID isn't a link's.")
            })
    public AdminTrendLinkResponse approveLink(@Parameter(description = "The link's ID.") @PathVariable String id) {
        return reviewLink(id, true);
    }

    @PostMapping(LINKS + "/{id}/reject")
    @PreAuthorize("hasAuthority('SCOPE_admin:write') and hasAuthority('PERMISSION_MANAGE_TAXONOMIES')")
    @Operation(operationId = "rejectTrendingLink", summary = "Keep a link out of trends",
            description = "The ID is the one the admin list gives. A link can be rejected before anyone shares it. "
                    + DECIDED,
            externalDocs = @ExternalDocumentation(url = DOCS),
            responses = {
                    @ApiResponse(responseCode = "200", description = "The link."),
                    @ApiResponse(responseCode = "404", description = "The ID isn't a link's.")
            })
    public AdminTrendLinkResponse rejectLink(@Parameter(description = "The link's ID.") @PathVariable String id) {
        return reviewLink(id, false);
    }

    private AdminTagResponse reviewTag(String id, boolean trendable) {
        return trends.reviewTag(id, trendable).map(tag -> tagResponses(List.of(tag)).getFirst())
                .orElseThrow(RecordNotFoundException::new);
    }

    private AdminTrendStatusResponse reviewStatus(String id, boolean trendable, TokenPrincipal token) {
        var reviewed = RequestParameters.uuid(id).flatMap(statusId -> trends.reviewStatus(statusId, trendable))
                .orElseThrow(RecordNotFoundException::new);
        return statusResponses(List.of(reviewed), token).stream().findFirst()
                .orElseThrow(RecordNotFoundException::new);
    }

    private AdminTrendLinkResponse reviewLink(String id, boolean trendable) {
        return trends.reviewLink(id, trendable).map(this::linkResponse).orElseThrow(RecordNotFoundException::new);
    }

    private List<AdminTagResponse> tagResponses(List<Trends.Reviewed<Trends.Sharing>> found) {
        var built = tags.trending(found.stream().map(Trends.Reviewed::item).toList(), Optional.empty());
        return IntStream.range(0, found.size())
                .mapToObj(i -> AdminTagResponse.of(built.get(i), trends.trendable(found.get(i)),
                        trends.requiresReview(found.get(i))))
                .toList();
    }

    /**
     * Statuses whose author can't be loaded are left out, as other lists do.
     */
    private List<AdminTrendStatusResponse> statusResponses(List<Trends.Reviewed<Status>> found, TokenPrincipal token) {
        var byId = found.stream().collect(Collectors.toMap(
                reviewed -> reviewed.item().id().toString(), Function.identity()));
        return statuses.list(found.stream().map(Trends.Reviewed::item).toList(), RequestParameters.viewer(token),
                        Optional.empty()).stream()
                .map(response -> {
                    var reviewed = Objects.requireNonNull(byId.get(response.id()));
                    return new AdminTrendStatusResponse(response, trends.trendable(reviewed),
                            trends.requiresReview(reviewed));
                })
                .toList();
    }

    private AdminTrendLinkResponse linkResponse(Trends.Reviewed<Trends.Sharing> link) {
        return new AdminTrendLinkResponse(TrendLinkResponse.from(link.item(), true), Trends.linkId(link.item().value()),
                trends.trendable(link), trends.requiresReview(link));
    }

    private ResponseEntity.BodyBuilder paged(String path, RequestParameters.OffsetPage page, int found) {
        var response = ResponseEntity.ok();
        PageLinks.addOffsetTo(response, instance, PATH + path, page.limit(), page.offset(), found);
        return response;
    }
}
