package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.actor.InstanceProperties;
import dev.biribiri.elysium.moderation.CanonicalEmailBlock;
import dev.biribiri.elysium.moderation.CanonicalEmailBlocks;
import dev.biribiri.elysium.moderation.InvalidEmailBlockException;
import io.swagger.v3.oas.annotations.ExternalDocumentation;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.parameters.RequestBody;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/**
 * Follows Mastodon's admin API for canonical email blocks.
 */
@RestController
@RequestMapping(CanonicalEmailBlocksController.PATH)
@Tag(name = "Admin: Email address blocks", description = """
        Keeping people from signing up with an email address. Needs an admin's token.""",
        externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "admin/canonical_email_blocks/"))
public class CanonicalEmailBlocksController {

    static final String PATH = "/api/v1/admin/canonical_email_blocks";

    private static final long MAX_BODY_BYTES = 8 * 1024;

    private final CanonicalEmailBlocks blocks;
    private final InstanceProperties instance;
    private final JsonBodies json;

    CanonicalEmailBlocksController(CanonicalEmailBlocks blocks, InstanceProperties instance, JsonBodies json) {
        this.blocks = blocks;
        this.instance = instance;
        this.json = json;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('SCOPE_admin:read:canonical_email_blocks') and hasAuthority('PERMISSION_MANAGE_BLOCKS')")
    @Operation(
            operationId = "listCanonicalEmailBlocks",
            summary = "List blocked email addresses",
            externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "admin/canonical_email_blocks/#get"),
            parameters = {
                    @Parameter(name = "limit", description = "Maximum number of results. Values outside 1 to "
                            + PageLimits.MAX_EMAIL_BLOCKS + " are clamped to them.",
                            schema = @Schema(type = "integer", defaultValue = "" + PageLimits.EMAIL_BLOCKS))
            },
            responses = {
                    @ApiResponse(responseCode = "200", description = "The blocks, newest first.")
            })
    public ResponseEntity<List<CanonicalEmailBlockResponse>> list(
            @RequestParam(required = false) String limit,
            @RequestParam(name = "max_id", required = false) String maxId,
            @RequestParam(name = "since_id", required = false) String sinceId,
            @RequestParam(name = "min_id", required = false) String minId) {
        var page = RequestParameters.emailBlockPage(limit, maxId, sinceId, minId);
        var found = blocks.list(page);
        var response = ResponseEntity.ok();
        PageLinks.addTo(response, instance, PATH, Map.of(), page.limit(), found.stream().map(CanonicalEmailBlock::id).toList());
        return response.body(found.stream().map(CanonicalEmailBlockResponse::from).toList());
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('SCOPE_admin:read:canonical_email_blocks') and hasAuthority('PERMISSION_MANAGE_BLOCKS')")
    @Operation(
            operationId = "getCanonicalEmailBlock",
            summary = "View an email address block",
            externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "admin/canonical_email_blocks/#get-one"),
            responses = {
                    @ApiResponse(responseCode = "200", description = "The block."),
                    @ApiResponse(responseCode = "404", description = ApiDocs.NOT_FOUND)
            })
    public CanonicalEmailBlockResponse get(@Parameter(description = ApiDocs.ID) @PathVariable String id) {
        return RequestParameters.uuid(id)
                .flatMap(blocks::find)
                .map(CanonicalEmailBlockResponse::from)
                .orElseThrow(RecordNotFoundException::new);
    }

    @PostMapping(path = "/test", consumes = {MediaType.APPLICATION_FORM_URLENCODED_VALUE, MediaType.MULTIPART_FORM_DATA_VALUE})
    @PreAuthorize("hasAuthority('SCOPE_admin:read:canonical_email_blocks') and hasAuthority('PERMISSION_MANAGE_BLOCKS')")
    public List<CanonicalEmailBlockResponse> testFromForm(@RequestParam MultiValueMap<String, String> form) {
        return test(form.toSingleValueMap());
    }

    @PostMapping(path = "/test", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAuthority('SCOPE_admin:read:canonical_email_blocks') and hasAuthority('PERMISSION_MANAGE_BLOCKS')")
    // The API docs combine both mappings into one operation, and this replaces what the other one documents.
    @Operation(
            operationId = "testCanonicalEmailBlocks",
            summary = "Find the block on an email address",
            description = """
                    Matches the address's variants too: case, dots before the `@`, and anything from a `+` up to the \
                    `@` don't matter.

                    Differences from Mastodon: a missing or invalid `email` gets 422.""",
            externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "admin/canonical_email_blocks/#test"),
            responses = {
                    @ApiResponse(responseCode = "200", description = "The block, or an empty list if there's none."),
                    @ApiResponse(responseCode = "413", description = "The body is too large."),
                    @ApiResponse(responseCode = "422", description = "The address is missing or invalid.")
            })
    @RequestBody(required = true, content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = TestedEmailBody.class)))
    public List<CanonicalEmailBlockResponse> testFromJson(HttpServletRequest request) throws IOException {
        return test(json.read(request, MAX_BODY_BYTES));
    }

    @PostMapping(consumes = {MediaType.APPLICATION_FORM_URLENCODED_VALUE, MediaType.MULTIPART_FORM_DATA_VALUE})
    @PreAuthorize("hasAuthority('SCOPE_admin:write:canonical_email_blocks') and hasAuthority('PERMISSION_MANAGE_BLOCKS')")
    public CanonicalEmailBlockResponse createFromForm(@RequestParam MultiValueMap<String, String> form) {
        return create(form.toSingleValueMap());
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAuthority('SCOPE_admin:write:canonical_email_blocks') and hasAuthority('PERMISSION_MANAGE_BLOCKS')")
    // The API docs combine both mappings into one operation, and this replaces what the other one documents.
    @Operation(
            operationId = "createCanonicalEmailBlock",
            summary = "Block an email address",
            description = """
                    Covers the address's variants too: case, dots before the `@`, and anything from a `+` up to the \
                    `@` don't matter. Only a hash is kept. Suspending a local account also blocks its address, until \
                    the suspension ends. Sign-ups with an invite aren't affected.

                    Differences from Mastodon: blocks also apply when an account changes its address.""",
            externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "admin/canonical_email_blocks/#create"),
            responses = {
                    @ApiResponse(responseCode = "200", description = "The new block."),
                    @ApiResponse(responseCode = "413", description = "The body is too large."),
                    @ApiResponse(responseCode = "422", description = """
                            The address or hash is missing or invalid, or already has a block.""")
            })
    @RequestBody(required = true, content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE,
            schema = @Schema(implementation = NewCanonicalEmailBlockBody.class)))
    public CanonicalEmailBlockResponse createFromJson(HttpServletRequest request) throws IOException {
        return create(json.read(request, MAX_BODY_BYTES));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('SCOPE_admin:write:canonical_email_blocks') and hasAuthority('PERMISSION_MANAGE_BLOCKS')")
    @Operation(
            operationId = "deleteCanonicalEmailBlock",
            summary = "Remove an email address block",
            externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "admin/canonical_email_blocks/#delete"),
            responses = {
                    @ApiResponse(responseCode = "200", description = "An empty object."),
                    @ApiResponse(responseCode = "404", description = ApiDocs.NOT_FOUND)
            })
    public Map<String, Object> delete(@Parameter(description = ApiDocs.ID) @PathVariable String id) {
        if (!RequestParameters.uuid(id).map(blocks::delete).orElse(false)) {
            throw new RecordNotFoundException();
        }
        return Map.of();
    }

    @ExceptionHandler
    ResponseEntity<Map<String, String>> invalid(InvalidEmailBlockException e) {
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_CONTENT).body(Map.of("error", e.getMessage()));
    }

    private List<CanonicalEmailBlockResponse> test(Map<String, ?> parameters) {
        return blocks.matching(RequestParameters.string(parameters, "email")).stream()
                .map(CanonicalEmailBlockResponse::from)
                .toList();
    }

    private CanonicalEmailBlockResponse create(Map<String, ?> parameters) {
        var email = RequestParameters.string(parameters, "email");
        var hash = RequestParameters.string(parameters, "canonical_email_hash");
        return CanonicalEmailBlockResponse.from(
                email == null && hash != null ? blocks.createFromHash(hash) : blocks.create(email));
    }

    /**
     * Only documents the body, which is read by hand.
     */
    @Schema(name = "TestedEmail")
    private record TestedEmailBody(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, example = "alice@mail.example") String email) {
    }

    /**
     * Only documents the body, which is read by hand.
     */
    @Schema(name = "NewCanonicalEmailBlock")
    private record NewCanonicalEmailBlockBody(
            @Schema(description = "The address to block.", example = "alice@mail.example") String email,
            @Schema(description = """
                    The hash of an address to block, such as from another server's block. It's ignored if there's an \
                    `email`.""")
            String canonical_email_hash) {
    }
}
