package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.auth.TokenPrincipal;
import dev.biribiri.elysium.content.BookmarkService;
import io.swagger.v3.oas.annotations.ExternalDocumentation;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Mastodon's list of the statuses the user has bookmarked. {@link StatusesController} bookmarks them.
 */
@RestController
@RequestMapping(BookmarksController.PATH)
@Tag(name = "Bookmarks", description = "The statuses the user has bookmarked. Statuses are bookmarked through the "
        + "statuses API.",
        externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "bookmarks/"))
public class BookmarksController {

    static final String PATH = "/api/v1/bookmarks";

    private final BookmarkService bookmarks;
    private final StatusResponses responses;

    BookmarksController(BookmarkService bookmarks, StatusResponses responses) {
        this.bookmarks = bookmarks;
        this.responses = responses;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('SCOPE_read:bookmarks')")
    @Operation(
            operationId = "getBookmarks",
            summary = "List the statuses the user has bookmarked",
            description = """
                    Pages are by when each status was bookmarked, and the cursors are the bookmarks' IDs in the `Link` \
                    header, not status IDs, as on Mastodon. Bookmark IDs are whole numbers, given as strings. Statuses the user can no longer see are excluded, so a page can \
                    be shorter than `limit` and still have more after it. Filters don't hide statuses here, but are \
                    given in `filtered`.

                    """ + ApiDocs.NEEDS_USER,
            externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "bookmarks/#get"),
            parameters = {
                    @Parameter(name = "folder_id", description = "Only lists the bookmarks in this folder, as on "
                            + "Pleroma."),
                    @Parameter(name = "limit", description = "Maximum number of results. Values outside 1 to "
                            + PageLimits.MAX_STATUSES + " are clamped to them.",
                            schema = @Schema(type = "integer", defaultValue = "" + PageLimits.STATUSES))
            },
            responses = {
                    @ApiResponse(responseCode = "200", description = "The statuses, most recent bookmark first."),
                    @ApiResponse(responseCode = "404", description = "The user has no such folder. Pleroma gives an empty "
                            + "list."),
                    @ApiResponse(responseCode = "422", description = "A cursor is not a bookmark ID, which is a whole number, or the token has no user.")
            })
    public ResponseEntity<List<StatusResponse>> list(
            @AuthenticationPrincipal TokenPrincipal token,
            @RequestParam(name = "folder_id", required = false) String folderId,
            @RequestParam(required = false) String limit,
            @RequestParam(name = "max_id", required = false) String maxId,
            @RequestParam(name = "since_id", required = false) String sinceId,
            @RequestParam(name = "min_id", required = false) String minId) {
        var viewer = token.actorId().orElseThrow(InvalidRequestException::requiresUser);
        var folder = Optional.ofNullable(RequestParameters.filter(folderId))
                .map(id -> RequestParameters.uuid(id).orElseThrow(RecordNotFoundException::new));
        var page = RequestParameters.numberPage(limit, maxId, sinceId, minId, PageLimits.STATUSES, PageLimits.MAX_STATUSES);
        var found = bookmarks.page(viewer, folder, page).orElseThrow(RecordNotFoundException::new);
        // Kept in the links, or the next page would be of every bookmark.
        var filters = folder.map(id -> Map.of("folder_id", id.toString())).orElse(Map.of());
        return responses.page(PATH, filters, page.limit(), found.bookmarkIds(), found.statuses(), Optional.of(viewer));
    }
}
