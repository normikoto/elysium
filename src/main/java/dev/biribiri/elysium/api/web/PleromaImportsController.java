package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.auth.TokenPrincipal;
import dev.biribiri.elysium.graph.RelationshipFiles;
import dev.biribiri.elysium.graph.RelationshipKind;
import io.swagger.v3.oas.annotations.ExternalDocumentation;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.parameters.RequestBody;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartHttpServletRequest;
import org.springframework.web.util.WebUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Pleroma's API for importing the accounts a user follows, blocks, or mutes, which pleroma-fe and akkoma-fe use, since
 * Mastodon has none. An import runs in the background, as one from the settings page does.
 */
@RestController
@Tag(name = "Imports", description = "Following, blocking, or muting a list of accounts at once, as Pleroma does.",
        externalDocs = @ExternalDocumentation(url = PleromaImportsController.DOCS))
public class PleromaImportsController {

    static final String DOCS = "https://docs.akkoma.dev/stable/development/API/pleroma_api/";

    /**
     * Pleroma's answer, a JSON string, which clients only check the status of.
     */
    private static final JsonNode STARTED = JsonNodeFactory.instance.stringNode("jobs started");

    /**
     * Room for the JSON around a list as large as a file can be.
     */
    private static final long MAX_JSON_BYTES = RelationshipFiles.MAX_FILE_SIZE + 1024;

    private static final String DIFFERENCES = """
            `list` is a file or a string. It's read as one of Mastodon's CSV exports when it starts with Mastodon's \
            header, with its other columns, and otherwise as addresses separated by line breaks or other whitespace. \
            Addresses without a domain are local accounts'.

            The import runs in the background, and the user can follow it on the `/settings/imports` page. It only \
            adds, and accounts that can't be found or added are skipped.

            Differences from Pleroma:

            """ + "- A list can have at most " + RelationshipFiles.MAX_ROWS + " accounts, and be at most 2 MiB.\n" + """
            - A user can only have one import running at once, and another one gets 422 until it's finished.
            - A list that can't be read gets 422, with an `error` saying why, rather than 500.

            """ + ApiDocs.NEEDS_USER;

    private static final String INVALID = """
            `list` is missing, too large, or not a list of addresses, it lists too many accounts, the user has an \
            import running already, or the token has no user.""";

    private final RelationshipFiles files;
    private final JsonBodies json;

    PleromaImportsController(RelationshipFiles files, JsonBodies json) {
        this.files = files;
        this.json = json;
    }

    @PostMapping("/api/pleroma/follow_import")
    @PreAuthorize("hasAuthority('SCOPE_write:follows')")
    @Operation(
            operationId = "importFollows",
            summary = "Follow a list of accounts",
            description = "Accounts that approve their followers get a follow request.\n\n" + DIFFERENCES,
            externalDocs = @ExternalDocumentation(url = DOCS + "#apipleromafollow_import"),
            responses = {
                    @ApiResponse(responseCode = "200", description = "The import has started."),
                    @ApiResponse(responseCode = "413", description = "The body is too large."),
                    @ApiResponse(responseCode = "422", description = INVALID)
            })
    @RequestBody(required = true, content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ImportBody.class)))
    public JsonNode importFollows(@AuthenticationPrincipal TokenPrincipal token, HttpServletRequest request)
            throws IOException {
        return start(token, RelationshipKind.FOLLOWS, request);
    }

    @PostMapping("/api/pleroma/blocks_import")
    @PreAuthorize("hasAuthority('SCOPE_write:blocks')")
    @Operation(
            operationId = "importBlocks",
            summary = "Block a list of accounts",
            description = DIFFERENCES,
            externalDocs = @ExternalDocumentation(url = DOCS + "#apipleromablocks_import"),
            responses = {
                    @ApiResponse(responseCode = "200", description = "The import has started."),
                    @ApiResponse(responseCode = "413", description = "The body is too large."),
                    @ApiResponse(responseCode = "422", description = INVALID)
            })
    @RequestBody(required = true, content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ImportBody.class)))
    public JsonNode importBlocks(@AuthenticationPrincipal TokenPrincipal token, HttpServletRequest request)
            throws IOException {
        return start(token, RelationshipKind.BLOCKS, request);
    }

    @PostMapping("/api/pleroma/mutes_import")
    @PreAuthorize("hasAuthority('SCOPE_write:mutes')")
    @Operation(
            operationId = "importMutes",
            summary = "Mute a list of accounts",
            description = """
                    Mutes that are new hide notifications too, unless a Mastodon export says otherwise. Mutes that \
                    were there already keep when they end.

                    """ + DIFFERENCES,
            externalDocs = @ExternalDocumentation(url = DOCS + "#apipleromamutes_import"),
            responses = {
                    @ApiResponse(responseCode = "200", description = "The import has started."),
                    @ApiResponse(responseCode = "413", description = "The body is too large."),
                    @ApiResponse(responseCode = "422", description = INVALID)
            })
    @RequestBody(required = true, content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ImportBody.class)))
    public JsonNode importMutes(@AuthenticationPrincipal TokenPrincipal token, HttpServletRequest request)
            throws IOException {
        return start(token, RelationshipKind.MUTES, request);
    }

    private JsonNode start(TokenPrincipal token, RelationshipKind kind, HttpServletRequest request) throws IOException {
        var account = token.actorId().orElseThrow(InvalidRequestException::requiresUser);
        files.startList(account, kind, list(request));
        return STARTED;
    }

    /**
     * Pleroma takes {@code list} as a file or as a string, so it's looked for as both.
     */
    private String list(HttpServletRequest request) throws IOException {
        // Spring Security wraps the request, so it's only multipart underneath.
        var multipart = WebUtils.getNativeRequest(request, MultipartHttpServletRequest.class);
        var file = multipart == null ? null : multipart.getFile("list");
        if (file != null) {
            // Before it's read, since Spring takes files as large as a video.
            if (file.getSize() > RelationshipFiles.MAX_FILE_SIZE) {
                throw new InvalidRequestException("Validation failed: list is too large to be a list of accounts");
            }
            return new String(file.getBytes(), StandardCharsets.UTF_8);
        }
        if (!(json.readAny(request, MAX_JSON_BYTES).get("list") instanceof String list) || list.isBlank()) {
            throw new InvalidRequestException("Validation failed: list is required");
        }
        if (list.length() > RelationshipFiles.MAX_FILE_SIZE) {
            throw new InvalidRequestException("Validation failed: list is too large to be a list of accounts");
        }
        return list;
    }

    /**
     * Only documents the body, which is read by hand.
     */
    @Schema(name = "PleromaImport")
    private record ImportBody(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = """
                    The accounts, as a file or a string: addresses separated by whitespace, or one of Mastodon's CSV \
                    exports.""")
            String list) {
    }
}
