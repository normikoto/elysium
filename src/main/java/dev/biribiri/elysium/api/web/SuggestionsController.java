package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.auth.TokenPrincipal;
import io.swagger.v3.oas.annotations.ExternalDocumentation;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * Mastodon's follow suggestions. This server never suggests accounts, so the lists are always empty. They exist because
 * apps call them when they open, and show a 404 as an error.
 */
@RestController
@Tag(name = "Suggestions", description = "Accounts to follow. This server never suggests any.",
        externalDocs = @ExternalDocumentation(url = SuggestionsController.DOCS))
public class SuggestionsController {

    static final String DOCS = ApiDocs.MASTODON_DOCS + "suggestions/";

    private static final String ALWAYS_EMPTY = """
            Differences from Mastodon: the list is always empty, since this server never suggests accounts. \
            `limit` is accepted and ignored. `read:accounts` is enough, rather than `read`.

            """;

    @GetMapping("/api/v2/suggestions")
    @PreAuthorize("hasAuthority('SCOPE_read:accounts')")
    @Operation(
            operationId = "getSuggestions",
            summary = "List accounts to follow",
            description = ALWAYS_EMPTY + ApiDocs.NEEDS_USER,
            externalDocs = @ExternalDocumentation(url = DOCS + "#v2"),
            parameters = @Parameter(name = "limit", description = "Ignored.", schema = @Schema(type = "integer")),
            responses = {
                    @ApiResponse(responseCode = "200", description = "An empty list."),
                    @ApiResponse(responseCode = "422", description = "The token has no user.")
            })
    public List<SuggestionResponse> list(@AuthenticationPrincipal TokenPrincipal token) {
        requireUser(token);
        return List.of();
    }

    @GetMapping("/api/v1/suggestions")
    @PreAuthorize("hasAuthority('SCOPE_read:accounts')")
    @Operation(
            operationId = "getSuggestionsV1",
            summary = "List accounts to follow (v1)",
            description = "Deprecated in Mastodon in favor of `GET /api/v2/suggestions`.\n\n" + ALWAYS_EMPTY
                    + ApiDocs.NEEDS_USER,
            deprecated = true,
            externalDocs = @ExternalDocumentation(url = DOCS + "#v1"),
            parameters = @Parameter(name = "limit", description = "Ignored.", schema = @Schema(type = "integer")),
            responses = {
                    @ApiResponse(responseCode = "200", description = "An empty list."),
                    @ApiResponse(responseCode = "422", description = "The token has no user.")
            })
    public List<AccountResponse> listV1(@AuthenticationPrincipal TokenPrincipal token) {
        requireUser(token);
        return List.of();
    }

    @DeleteMapping("/api/v1/suggestions/{accountId}")
    // Mastodon's documentation says read, though its code asks for write, so apps may hold either.
    @PreAuthorize("hasAnyAuthority('SCOPE_read:accounts', 'SCOPE_write:accounts')")
    @Operation(
            operationId = "removeSuggestion",
            summary = "Stop suggesting an account",
            description = """
                    Does nothing, since no account is ever suggested. As on Mastodon, any ID succeeds.

                    Differences from Mastodon: `read:accounts` is enough as well as `write:accounts`, since Mastodon's \
                    documentation asks for `read`.

                    """ + ApiDocs.NEEDS_USER,
            externalDocs = @ExternalDocumentation(url = DOCS + "#remove"),
            responses = {
                    @ApiResponse(responseCode = "200", description = "An empty object."),
                    @ApiResponse(responseCode = "422", description = "The token has no user.")
            })
    public Map<String, Object> remove(
            @AuthenticationPrincipal TokenPrincipal token,
            @Parameter(description = "The account's ID.") @PathVariable String accountId) {
        requireUser(token);
        return Map.of();
    }

    private static void requireUser(TokenPrincipal token) {
        if (token.actorId().isEmpty()) {
            throw InvalidRequestException.requiresUser();
        }
    }

    /**
     * Mastodon's Suggestion entity, which only describes what a list would hold.
     */
    @Schema(name = "Suggestion", description = "Mastodon's Suggestion entity.")
    record SuggestionResponse(
            @Schema(allowableValues = {"staff", "past_interactions", "global"}, deprecated = true) String source,
            @Schema(description = "Why the account is suggested.") List<String> sources,
            AccountResponse account) {
    }
}
