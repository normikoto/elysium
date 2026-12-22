package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.actor.InstanceProperties;
import dev.biribiri.elysium.moderation.InvalidIpBlockException;
import dev.biribiri.elysium.moderation.IpBlock;
import dev.biribiri.elysium.moderation.IpBlocks;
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
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/**
 * Follows Mastodon's admin API for IP blocks, except that nobody can cut off their own address.
 */
@RestController
@RequestMapping(IpBlocksController.PATH)
@Tag(name = "Admin: IP blocks", description = """
        Keeping IP addresses from signing up, or from using the server at all. Needs an admin's token.""",
        externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "admin/ip_blocks/"))
public class IpBlocksController {

    static final String PATH = "/api/v1/admin/ip_blocks";

    /**
     * Room for the longest comment, in which a character can take up 12 bytes of JSON, and the other fields.
     */
    private static final long MAX_BODY_BYTES = IpBlocks.MAX_COMMENT_LENGTH * 12L + 4 * 1024;

    private final IpBlocks blocks;
    private final InstanceProperties instance;
    private final JsonBodies json;

    IpBlocksController(IpBlocks blocks, InstanceProperties instance, JsonBodies json) {
        this.blocks = blocks;
        this.instance = instance;
        this.json = json;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('SCOPE_admin:read:ip_blocks') and hasAuthority('PERMISSION_MANAGE_BLOCKS')")
    @Operation(
            operationId = "listIpBlocks",
            summary = "List blocked IP addresses",
            description = "Expired blocks aren't listed.",
            externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "admin/ip_blocks/#get"),
            parameters = {
                    @Parameter(name = "limit", description = "Maximum number of results. Values outside 1 to "
                            + PageLimits.MAX_IP_BLOCKS + " are clamped to them.",
                            schema = @Schema(type = "integer", defaultValue = "" + PageLimits.IP_BLOCKS))
            },
            responses = {
                    @ApiResponse(responseCode = "200", description = "The blocks, newest first.")
            })
    public ResponseEntity<List<IpBlockResponse>> list(
            @RequestParam(required = false) String limit,
            @RequestParam(name = "max_id", required = false) String maxId,
            @RequestParam(name = "since_id", required = false) String sinceId,
            @RequestParam(name = "min_id", required = false) String minId) {
        var page = RequestParameters.ipBlockPage(limit, maxId, sinceId, minId);
        var found = blocks.list(page);
        var response = ResponseEntity.ok();
        PageLinks.addTo(response, instance, PATH, Map.of(), page.limit(), found.stream().map(IpBlock::id).toList());
        return response.body(found.stream().map(IpBlockResponse::from).toList());
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('SCOPE_admin:read:ip_blocks') and hasAuthority('PERMISSION_MANAGE_BLOCKS')")
    @Operation(
            operationId = "getIpBlock",
            summary = "View an IP block",
            externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "admin/ip_blocks/#get-one"),
            responses = {
                    @ApiResponse(responseCode = "200", description = "The block."),
                    @ApiResponse(responseCode = "404", description = ApiDocs.NOT_FOUND)
            })
    public IpBlockResponse get(@Parameter(description = ApiDocs.ID) @PathVariable String id) {
        return RequestParameters.uuid(id)
                .flatMap(blocks::find)
                .map(IpBlockResponse::from)
                .orElseThrow(RecordNotFoundException::new);
    }

    @PostMapping(consumes = {MediaType.APPLICATION_FORM_URLENCODED_VALUE, MediaType.MULTIPART_FORM_DATA_VALUE})
    @PreAuthorize("hasAuthority('SCOPE_admin:write:ip_blocks') and hasAuthority('PERMISSION_MANAGE_BLOCKS')")
    public IpBlockResponse createFromForm(@RequestParam MultiValueMap<String, String> form, HttpServletRequest request) {
        return create(form.toSingleValueMap(), request);
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAuthority('SCOPE_admin:write:ip_blocks') and hasAuthority('PERMISSION_MANAGE_BLOCKS')")
    // The API docs combine both mappings into one operation, and this replaces what the other one documents.
    @Operation(
            operationId = "createIpBlock",
            summary = "Block an IP address or range",
            description = """
                    If several blocks cover an address, the strictest applies. `no_access` refuses other servers' \
                    requests too.

                    Differences from Mastodon:

                    - `ip` is required, rather than defaulting to `0.0.0.0/32`.
                    - A `no_access` block can't cover the address that the request comes from.
                    - `comment` can be up to\s""" + IpBlocks.MAX_COMMENT_LENGTH + " characters.",
            externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "admin/ip_blocks/#create"),
            responses = {
                    @ApiResponse(responseCode = "200", description = "The new block."),
                    @ApiResponse(responseCode = "413", description = "The body is too large."),
                    @ApiResponse(responseCode = "422", description = """
                            The address or severity is missing or invalid, another field is refused, the range already \
                            has a block, or the block would cut off whoever is making it.""")
            })
    @RequestBody(required = true, content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = NewIpBlockBody.class)))
    public IpBlockResponse createFromJson(HttpServletRequest request) throws IOException {
        return create(json.read(request, MAX_BODY_BYTES), request);
    }

    @PutMapping(path = "/{id}", consumes = {MediaType.APPLICATION_FORM_URLENCODED_VALUE, MediaType.MULTIPART_FORM_DATA_VALUE})
    @PreAuthorize("hasAuthority('SCOPE_admin:write:ip_blocks') and hasAuthority('PERMISSION_MANAGE_BLOCKS')")
    public IpBlockResponse updateFromForm(
            @Parameter(description = ApiDocs.ID) @PathVariable String id,
            @RequestParam MultiValueMap<String, String> form,
            HttpServletRequest request) {
        return update(id, form.toSingleValueMap(), request);
    }

    @PutMapping(path = "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAuthority('SCOPE_admin:write:ip_blocks') and hasAuthority('PERMISSION_MANAGE_BLOCKS')")
    // The API docs combine both mappings into one operation, and this replaces what the other one documents.
    @Operation(
            operationId = "updateIpBlock",
            summary = "Change an IP block",
            description = """
                    What's left out stays as it is. An empty `comment` removes it, and an empty `expires_in` makes the \
                    block never expire.

                    Differences from Mastodon: a `no_access` block can't cover the address that the request comes from.""",
            externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "admin/ip_blocks/#update"),
            responses = {
                    @ApiResponse(responseCode = "200", description = "The block, as changed."),
                    @ApiResponse(responseCode = "404", description = ApiDocs.NOT_FOUND),
                    @ApiResponse(responseCode = "413", description = "The body is too large."),
                    @ApiResponse(responseCode = "422", description = """
                            A field is refused, another block has the range, or the block would cut off whoever is \
                            changing it.""")
            })
    @RequestBody(required = true, content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = IpBlockChangeBody.class)))
    public IpBlockResponse updateFromJson(
            @Parameter(description = ApiDocs.ID) @PathVariable String id,
            HttpServletRequest request) throws IOException {
        return update(id, json.read(request, MAX_BODY_BYTES), request);
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('SCOPE_admin:write:ip_blocks') and hasAuthority('PERMISSION_MANAGE_BLOCKS')")
    @Operation(
            operationId = "deleteIpBlock",
            summary = "Remove an IP block",
            externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "admin/ip_blocks/#delete"),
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
    ResponseEntity<Map<String, String>> invalid(InvalidIpBlockException e) {
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_CONTENT).body(Map.of("error", e.getMessage()));
    }

    private IpBlockResponse create(Map<String, ?> parameters, HttpServletRequest request) {
        return IpBlockResponse.from(blocks.create(
                RequestParameters.string(parameters, "ip"),
                IpBlock.Severity.fromValue(RequestParameters.string(parameters, "severity")),
                RequestParameters.string(parameters, "comment"),
                RequestParameters.expiresAt(parameters),
                request.getRemoteAddr()));
    }

    /**
     * Only a comment or expiry that's left out stays as it is, since an empty one clears it.
     */
    private IpBlockResponse update(String id, Map<String, ?> parameters, HttpServletRequest request) {
        var severity = RequestParameters.string(parameters, "severity");
        var comment = RequestParameters.string(parameters, "comment");
        if (comment == null && parameters.containsKey("comment")) {
            comment = "";
        }
        return blocks.update(
                        RequestParameters.uuid(id).orElseThrow(RecordNotFoundException::new),
                        RequestParameters.string(parameters, "ip"),
                        severity == null ? null : IpBlock.Severity.fromValue(severity),
                        comment,
                        parameters.containsKey("expires_in")
                                ? new IpBlocks.Expiry(RequestParameters.expiresAt(parameters))
                                : null,
                        request.getRemoteAddr())
                .map(IpBlockResponse::from)
                .orElseThrow(RecordNotFoundException::new);
    }

    /**
     * Only documents the body, which is read by hand.
     */
    @Schema(name = "NewIpBlock")
    private record NewIpBlockBody(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, example = "192.0.2.0/24", description = """
                    An IPv4 or IPv6 address, or a range in CIDR notation.""")
            String ip,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                    allowableValues = {"sign_up_requires_approval", "sign_up_block", "no_access"}, description = """
                    `sign_up_requires_approval` makes sign-ups wait for an admin, and `sign_up_block` refuses them, both \
                    even with an invite. `no_access` refuses every request.""")
            String severity,
            @Schema(description = "A note for admins, of up to " + IpBlocks.MAX_COMMENT_LENGTH + " characters.")
            String comment,
            @Schema(description = "How many seconds until the block expires. Without it, it never does.")
            Integer expires_in) {
    }

    /**
     * Only documents the body, which is read by hand.
     */
    @Schema(name = "IpBlockChange")
    private record IpBlockChangeBody(
            @Schema(description = "An address or range to block instead. Leaving it out keeps it.")
            String ip,
            @Schema(allowableValues = {"sign_up_requires_approval", "sign_up_block", "no_access"},
                    description = "Leaving it out keeps it.")
            String severity,
            @Schema(description = "A note for admins, of up to " + IpBlocks.MAX_COMMENT_LENGTH
                    + " characters. An empty value removes it, and leaving it out keeps it.")
            String comment,
            @Schema(description = "How many seconds until the block expires. Empty, it never does, and leaving it out "
                    + "keeps when it does.")
            Integer expires_in) {
    }
}
