package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.actor.InstanceProperties;
import dev.biribiri.elysium.moderation.EmailDomainBlock;
import dev.biribiri.elysium.moderation.EmailDomainBlocks;
import dev.biribiri.elysium.moderation.InvalidDomainBlockException;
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
 * Follows Mastodon's admin API for email domain blocks, except that attempts to sign up aren't counted.
 */
@RestController
@RequestMapping(EmailDomainBlocksController.PATH)
@Tag(name = "Admin: Email domain blocks", description = """
        Keeping people from signing up with an email provider, or making them wait for approval. Needs an admin's token.""",
        externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "admin/email_domain_blocks/"))
public class EmailDomainBlocksController {

    static final String PATH = "/api/v1/admin/email_domain_blocks";

    private static final long MAX_BODY_BYTES = 8 * 1024;

    private final EmailDomainBlocks blocks;
    private final InstanceProperties instance;
    private final JsonBodies json;

    EmailDomainBlocksController(EmailDomainBlocks blocks, InstanceProperties instance, JsonBodies json) {
        this.blocks = blocks;
        this.instance = instance;
        this.json = json;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('SCOPE_admin:read:email_domain_blocks') and hasAuthority('PERMISSION_MANAGE_BLOCKS')")
    @Operation(
            operationId = "listEmailDomainBlocks",
            summary = "List blocked email domains",
            externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "admin/email_domain_blocks/#get"),
            parameters = {
                    @Parameter(name = "limit", description = "Maximum number of results. Values outside 1 to "
                            + PageLimits.MAX_EMAIL_BLOCKS + " are clamped to them.",
                            schema = @Schema(type = "integer", defaultValue = "" + PageLimits.EMAIL_BLOCKS))
            },
            responses = {
                    @ApiResponse(responseCode = "200", description = "The blocks, newest first.")
            })
    public ResponseEntity<List<EmailDomainBlockResponse>> list(
            @RequestParam(required = false) String limit,
            @RequestParam(name = "max_id", required = false) String maxId,
            @RequestParam(name = "since_id", required = false) String sinceId,
            @RequestParam(name = "min_id", required = false) String minId) {
        var page = RequestParameters.emailBlockPage(limit, maxId, sinceId, minId);
        var found = blocks.list(page);
        var response = ResponseEntity.ok();
        PageLinks.addTo(response, instance, PATH, Map.of(), page.limit(), found.stream().map(EmailDomainBlock::id).toList());
        return response.body(found.stream().map(EmailDomainBlockResponse::from).toList());
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('SCOPE_admin:read:email_domain_blocks') and hasAuthority('PERMISSION_MANAGE_BLOCKS')")
    @Operation(
            operationId = "getEmailDomainBlock",
            summary = "View an email domain block",
            externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "admin/email_domain_blocks/#get-one"),
            responses = {
                    @ApiResponse(responseCode = "200", description = "The block."),
                    @ApiResponse(responseCode = "404", description = ApiDocs.NOT_FOUND)
            })
    public EmailDomainBlockResponse get(@Parameter(description = ApiDocs.ID) @PathVariable String id) {
        return RequestParameters.uuid(id)
                .flatMap(blocks::find)
                .map(EmailDomainBlockResponse::from)
                .orElseThrow(RecordNotFoundException::new);
    }

    @PostMapping(consumes = {MediaType.APPLICATION_FORM_URLENCODED_VALUE, MediaType.MULTIPART_FORM_DATA_VALUE})
    @PreAuthorize("hasAuthority('SCOPE_admin:write:email_domain_blocks') and hasAuthority('PERMISSION_MANAGE_BLOCKS')")
    public EmailDomainBlockResponse createFromForm(@RequestParam MultiValueMap<String, String> form) {
        return create(form.toSingleValueMap());
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAuthority('SCOPE_admin:write:email_domain_blocks') and hasAuthority('PERMISSION_MANAGE_BLOCKS')")
    // The API docs combine both mappings into one operation, and this replaces what the other one documents.
    @Operation(
            operationId = "createEmailDomainBlock",
            summary = "Block an email domain",
            description = """
                    Covers addresses at the domain and its subdomains, and at any domain whose MX records point to \
                    them. Blocking a large mail host's domain therefore stops every domain it receives email for. \
                    Sign-ups with an invite aren't affected.

                    Differences from Mastodon: a whole top-level domain can't be blocked, and blocks also apply when \
                    an account changes its address.""",
            externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "admin/email_domain_blocks/#create"),
            responses = {
                    @ApiResponse(responseCode = "200", description = "The new block."),
                    @ApiResponse(responseCode = "413", description = "The body is too large."),
                    @ApiResponse(responseCode = "422", description = """
                            The domain is missing or invalid, or already has a block.""")
            })
    @RequestBody(required = true, content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE,
            schema = @Schema(implementation = NewEmailDomainBlockBody.class)))
    public EmailDomainBlockResponse createFromJson(HttpServletRequest request) throws IOException {
        return create(json.read(request, MAX_BODY_BYTES));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('SCOPE_admin:write:email_domain_blocks') and hasAuthority('PERMISSION_MANAGE_BLOCKS')")
    @Operation(
            operationId = "deleteEmailDomainBlock",
            summary = "Remove an email domain block",
            externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "admin/email_domain_blocks/#delete"),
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

    @ExceptionHandler({InvalidDomainBlockException.class, InvalidEmailBlockException.class})
    ResponseEntity<Map<String, String>> invalid(RuntimeException e) {
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_CONTENT).body(Map.of("error", e.getMessage()));
    }

    private EmailDomainBlockResponse create(Map<String, ?> parameters) {
        return EmailDomainBlockResponse.from(blocks.create(
                RequestParameters.string(parameters, "domain"),
                RequestParameters.flag(parameters, "allow_with_approval")));
    }

    /**
     * Only documents the body, which is read by hand.
     */
    @Schema(name = "NewEmailDomainBlock")
    private record NewEmailDomainBlockBody(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, example = "mail.example") String domain,
            @Schema(defaultValue = "false", description = """
                    Makes sign-ups wait for an admin instead of refusing them.""")
            boolean allow_with_approval) {
    }
}
