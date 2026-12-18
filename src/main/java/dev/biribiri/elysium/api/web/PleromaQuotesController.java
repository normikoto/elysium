package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.auth.TokenPrincipal;
import io.swagger.v3.oas.annotations.ExternalDocumentation;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Pleroma's path for a status's quotes, which pleroma-fe reads rather than Mastodon's.
 */
@RestController
@Tag(name = "Statuses")
public class PleromaQuotesController {

    private final QuotePages quotePages;

    PleromaQuotesController(QuotePages quotePages) {
        this.quotePages = quotePages;
    }

    @GetMapping("/api/v1/pleroma/statuses/{id}/quotes")
    @PreAuthorize("hasAuthority('SCOPE_read:statuses')")
    @Operation(
            operationId = "getPleromaStatusQuotes",
            summary = "View a status's quotes, at Pleroma's path",
            description = """
                    The same as `GET /api/v1/statuses/:id/quotes`: the accepted quotes of a status that the user can \
                    see, newest first. Only quotes stored here are listed. A boost's ID lists the quotes of the status \
                    it boosts.

                    """ + ApiDocs.NEEDS_USER,
            externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "statuses/#quotes"),
            responses = {
                    @ApiResponse(responseCode = "200", description = "The quotes."),
                    @ApiResponse(responseCode = "404", description = ApiDocs.NOT_FOUND),
                    @ApiResponse(responseCode = "422", description = "The token has no user, or a cursor is invalid.")
            })
    public ResponseEntity<List<StatusResponse>> quotes(
            @AuthenticationPrincipal TokenPrincipal token, @Parameter(description = ApiDocs.ID) @PathVariable String id,
            @RequestParam(required = false) @Nullable String limit,
            @RequestParam(name = "max_id", required = false) @Nullable String maxId,
            @RequestParam(name = "since_id", required = false) @Nullable String sinceId,
            @RequestParam(name = "min_id", required = false) @Nullable String minId) {
        var viewer = token.actorId().orElseThrow(InvalidRequestException::requiresUser);
        return quotePages.page("/api/v1/pleroma/statuses/", "/quotes", viewer, id, limit, maxId, sinceId, minId);
    }
}
