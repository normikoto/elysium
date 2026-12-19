package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.actor.InstanceProperties;
import dev.biribiri.elysium.moderation.DomainAllow;
import dev.biribiri.elysium.moderation.DomainAllows;
import dev.biribiri.elysium.moderation.InvalidDomainAllowException;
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
 * Follows Mastodon's admin API for domain allows, which decide who this server federates with in allowlist mode.
 */
@RestController
@RequestMapping(DomainAllowsController.PATH)
@Tag(name = "Admin: domain allows", description = """
        The servers this one federates with while allowlist mode is on, as with Mastodon's limited federation mode. \
        Needs an admin's token. Allowlist mode itself is turned on and off at `/admin/domain-allows`.""",
        externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "admin/domain_allows/"))
public class DomainAllowsController {

    static final String PATH = "/api/v1/admin/domain_allows";

    private static final long MAX_BODY_BYTES = 4 * 1024;

    private final DomainAllows allows;
    private final InstanceProperties instance;
    private final JsonBodies json;

    DomainAllowsController(DomainAllows allows, InstanceProperties instance, JsonBodies json) {
        this.allows = allows;
        this.instance = instance;
        this.json = json;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('SCOPE_admin:read:domain_allows') and hasAuthority('PERMISSION_MANAGE_FEDERATION')")
    @Operation(
            operationId = "listDomainAllows",
            summary = "List allowed domains",
            externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "admin/domain_allows/#get"),
            parameters = {
                    @Parameter(name = "limit", description = "Maximum number of results. Values outside 1 to "
                            + PageLimits.MAX_DOMAIN_ALLOWS + " are clamped to them.",
                            schema = @Schema(type = "integer", defaultValue = "" + PageLimits.DOMAIN_ALLOWS))
            },
            responses = {
                    @ApiResponse(responseCode = "200", description = "The allows, newest first.")
            })
    public ResponseEntity<List<DomainAllowResponse>> list(
            @RequestParam(required = false) String limit,
            @RequestParam(name = "max_id", required = false) String maxId,
            @RequestParam(name = "since_id", required = false) String sinceId,
            @RequestParam(name = "min_id", required = false) String minId) {
        var page = RequestParameters.domainAllowPage(limit, maxId, sinceId, minId);
        var found = allows.list(page);
        var response = ResponseEntity.ok();
        PageLinks.addTo(response, instance, PATH, Map.of(), page.limit(), found.stream().map(DomainAllow::id).toList());
        return response.body(found.stream().map(DomainAllowResponse::from).toList());
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('SCOPE_admin:read:domain_allows') and hasAuthority('PERMISSION_MANAGE_FEDERATION')")
    @Operation(
            operationId = "getDomainAllow",
            summary = "View an allowed domain",
            externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "admin/domain_allows/#get-one"),
            responses = {
                    @ApiResponse(responseCode = "200", description = "The allow."),
                    @ApiResponse(responseCode = "404", description = ApiDocs.NOT_FOUND)
            })
    public DomainAllowResponse get(@Parameter(description = ApiDocs.ID) @PathVariable String id) {
        return RequestParameters.uuid(id)
                .flatMap(allows::find)
                .map(DomainAllowResponse::from)
                .orElseThrow(RecordNotFoundException::new);
    }

    @PostMapping(consumes = {MediaType.APPLICATION_FORM_URLENCODED_VALUE, MediaType.MULTIPART_FORM_DATA_VALUE})
    @PreAuthorize("hasAuthority('SCOPE_admin:write:domain_allows') and hasAuthority('PERMISSION_MANAGE_FEDERATION')")
    public DomainAllowResponse createFromForm(@RequestParam MultiValueMap<String, String> form) {
        return create(form.toSingleValueMap());
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAuthority('SCOPE_admin:write:domain_allows') and hasAuthority('PERMISSION_MANAGE_FEDERATION')")
    // The API docs combine both mappings into one operation, and this replaces what the other one documents.
    @Operation(
            operationId = "createDomainAllow",
            summary = "Allow a domain",
            description = """
                    Allowing a domain that's already allowed returns its allow, as on Mastodon. An allow covers the \
                    domain's subdomains and every port.

                    Differences from Mastodon: a domain with a wildcard, a port, or a URL's other parts is refused, \
                    as are IP addresses and a domain with only one label such as `com`. A Unicode domain that \
                    converting would change, such as `faß.example`, must be sent in its `xn--` form.""",
            externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "admin/domain_allows/#create"),
            responses = {
                    @ApiResponse(responseCode = "200", description = "The new allow, or the domain's existing one."),
                    @ApiResponse(responseCode = "413", description = "The body is too large."),
                    @ApiResponse(responseCode = "422", description = "The domain is missing or refused.")
            })
    @RequestBody(required = true, content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = NewDomainAllowBody.class)))
    public DomainAllowResponse createFromJson(HttpServletRequest request) throws IOException {
        return create(json.read(request, MAX_BODY_BYTES));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('SCOPE_admin:write:domain_allows') and hasAuthority('PERMISSION_MANAGE_FEDERATION')")
    @Operation(
            operationId = "deleteDomainAllow",
            summary = "Stop allowing a domain",
            description = """
                    While allowlist mode is on, what's stored from the server is removed, as with a suspension, \
                    unless another allow still covers it, and nothing more is accepted from it or sent to it. \
                    Allowing it again doesn't bring back what was removed.""",
            externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "admin/domain_allows/#delete"),
            responses = {
                    @ApiResponse(responseCode = "200", description = "An empty object."),
                    @ApiResponse(responseCode = "404", description = ApiDocs.NOT_FOUND)
            })
    public Map<String, Object> delete(@Parameter(description = ApiDocs.ID) @PathVariable String id) {
        if (!RequestParameters.uuid(id).map(allows::delete).orElse(false)) {
            throw new RecordNotFoundException();
        }
        return Map.of();
    }

    @ExceptionHandler
    ResponseEntity<Map<String, String>> invalid(InvalidDomainAllowException e) {
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_CONTENT).body(Map.of("error", e.getMessage()));
    }

    private DomainAllowResponse create(Map<String, ?> parameters) {
        return DomainAllowResponse.from(allows.create(RequestParameters.string(parameters, "domain")));
    }

    /**
     * Only documents the body, which is read by hand.
     */
    @Schema(name = "NewDomainAllow")
    private record NewDomainAllowBody(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = """
                    The domain, which also covers its subdomains and every port.""")
            String domain) {
    }
}
