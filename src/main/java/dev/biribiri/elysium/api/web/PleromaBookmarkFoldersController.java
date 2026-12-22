package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.actor.InstanceProperties;
import dev.biribiri.elysium.auth.TokenPrincipal;
import dev.biribiri.elysium.content.BookmarkFolder;
import dev.biribiri.elysium.content.BookmarkFolders;
import io.swagger.v3.oas.annotations.ExternalDocumentation;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.parameters.RequestBody;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.jspecify.annotations.Nullable;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Pleroma's folders for bookmarks, which Mastodon doesn't have. {@link StatusesController} files bookmarks in them, and
 * {@link BookmarksController} lists what's in one.
 */
@RestController
@RequestMapping("/api/v1/pleroma/bookmark_folders")
@Tag(name = "Bookmarks")
public class PleromaBookmarkFoldersController {

    /**
     * Room for the longest name and emoji, with every character escaped.
     */
    private static final long MAX_BODY_BYTES = 4 * 1024;

    private static final String DOCS = "https://docs.pleroma.social/backend/development/API/pleroma_api/";

    private static final String LIMITS = "A user can have up to " + BookmarkFolders.MAX_FOLDERS
            + " folders, where Pleroma has no limit. A name can have up to " + BookmarkFolders.MAX_NAME_LENGTH
            + " characters, and each of a user's folders needs a different one.";

    private final BookmarkFolders folders;
    private final JsonBodies json;
    private final InstanceProperties instance;

    PleromaBookmarkFoldersController(BookmarkFolders folders, JsonBodies json, InstanceProperties instance) {
        this.folders = folders;
        this.json = json;
        this.instance = instance;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('SCOPE_read:bookmarks')")
    @Operation(
            operationId = "listBookmarkFolders",
            summary = "List the user's bookmark folders",
            description = "Oldest first.\n\n" + ApiDocs.NEEDS_USER,
            externalDocs = @ExternalDocumentation(url = DOCS),
            responses = {
                    @ApiResponse(responseCode = "200", description = "The folders."),
                    @ApiResponse(responseCode = "422", description = "The token does not identify a user.")
            })
    public List<BookmarkFolderResponse> list(@AuthenticationPrincipal TokenPrincipal token) {
        return folders.all(viewer(token)).stream().map(this::response).toList();
    }

    @PostMapping
    @PreAuthorize("hasAuthority('SCOPE_write:bookmarks')")
    @Operation(
            operationId = "createBookmarkFolder",
            summary = "Create a bookmark folder",
            description = LIMITS + "\n\n" + ApiDocs.NEEDS_USER,
            externalDocs = @ExternalDocumentation(url = DOCS),
            responses = {
                    @ApiResponse(responseCode = "200", description = "The new folder."),
                    @ApiResponse(responseCode = "413", description = "The body is too large."),
                    @ApiResponse(responseCode = "422", description = """
                            The name is missing, blank, too long, or taken, the emoji isn't valid, the user has as many \
                            folders as they can, or the token has no user.""")
            })
    @RequestBody(content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = NewFolderBody.class)))
    public BookmarkFolderResponse create(@AuthenticationPrincipal TokenPrincipal token, HttpServletRequest request)
            throws IOException {
        var viewer = viewer(token);
        var parameters = json.readAny(request, MAX_BODY_BYTES);
        return folders.create(viewer, name(parameters), RequestParameters.string(parameters, "emoji"))
                .map(this::response).orElseThrow(RecordNotFoundException::new);
    }

    @PatchMapping("/{id}")
    @PreAuthorize("hasAuthority('SCOPE_write:bookmarks')")
    @Operation(
            operationId = "updateBookmarkFolder",
            summary = "Update a bookmark folder",
            description = """
                    What's left out stays as it is. On Pleroma, leaving out `emoji` removes it. Another user's folder \
                    gets 404, rather than Pleroma's 403.

                    """ + LIMITS + "\n\n" + ApiDocs.NEEDS_USER,
            externalDocs = @ExternalDocumentation(url = DOCS),
            responses = {
                    @ApiResponse(responseCode = "200", description = "The folder, as changed."),
                    @ApiResponse(responseCode = "404", description = ApiDocs.NOT_FOUND),
                    @ApiResponse(responseCode = "413", description = "The body is too large."),
                    @ApiResponse(responseCode = "422", description = """
                            The name is blank, too long, or taken, the emoji isn't valid, or the token has no user.""")
            })
    @RequestBody(content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = FolderChangeBody.class)))
    public BookmarkFolderResponse update(@AuthenticationPrincipal TokenPrincipal token,
                                         @Parameter(description = ApiDocs.ID) @PathVariable String id,
                                         HttpServletRequest request) throws IOException {
        var viewer = viewer(token);
        var folderId = RequestParameters.uuid(id).orElseThrow(RecordNotFoundException::new);
        var parameters = json.readAny(request, MAX_BODY_BYTES);
        var emoji = parameters.containsKey("emoji")
                ? new BookmarkFolders.EmojiChange(RequestParameters.string(parameters, "emoji")) : null;
        return folders.update(viewer, folderId, name(parameters), emoji)
                .map(this::response).orElseThrow(RecordNotFoundException::new);
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('SCOPE_write:bookmarks')")
    @Operation(
            operationId = "deleteBookmarkFolder",
            summary = "Delete a bookmark folder",
            description = """
                    Keeps the bookmarks in it, which are then in no folder. Another user's folder gets 404, rather than \
                    Pleroma's 403.

                    """ + ApiDocs.NEEDS_USER,
            externalDocs = @ExternalDocumentation(url = DOCS),
            responses = {
                    @ApiResponse(responseCode = "200", description = "The folder, now deleted."),
                    @ApiResponse(responseCode = "404", description = ApiDocs.NOT_FOUND),
                    @ApiResponse(responseCode = "422", description = "The token does not identify a user.")
            })
    public BookmarkFolderResponse delete(@AuthenticationPrincipal TokenPrincipal token,
                                         @Parameter(description = ApiDocs.ID) @PathVariable String id) {
        var viewer = viewer(token);
        return RequestParameters.uuid(id).flatMap(folderId -> folders.delete(viewer, folderId))
                .map(this::response).orElseThrow(RecordNotFoundException::new);
    }

    private BookmarkFolderResponse response(BookmarkFolder folder) {
        return BookmarkFolderResponse.from(folder, instance);
    }

    private static UUID viewer(TokenPrincipal token) {
        return token.actorId().orElseThrow(InvalidRequestException::requiresUser);
    }

    /**
     * An empty name is refused rather than read as missing, so that clearing it in pleroma-fe doesn't look like it saved.
     */
    private static @Nullable String name(Map<String, ?> parameters) {
        return "".equals(parameters.get("name")) ? "" : RequestParameters.string(parameters, "name");
    }

    /**
     * Only documents the body, which is read by hand.
     */
    @Schema(name = "NewBookmarkFolder")
    private record NewFolderBody(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String name,
            @Schema(nullable = true, description = """
                    One Unicode emoji, or the shortcode of one of this server's custom emoji, with or without colons. \
                    Null or empty for none.""") String emoji) {
    }

    /**
     * Only documents the body, which is read by hand.
     */
    @Schema(name = "BookmarkFolderChange")
    private record FolderChangeBody(
            @Schema(nullable = true, description = "Null keeps the name.") String name,
            @Schema(nullable = true, description = "As in NewBookmarkFolder. Null or empty removes it.") String emoji) {
    }
}
