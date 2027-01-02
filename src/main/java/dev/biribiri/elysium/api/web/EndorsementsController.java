package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.actor.Actor;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.actor.IdPage;
import dev.biribiri.elysium.actor.InstanceProperties;
import dev.biribiri.elysium.auth.TokenPrincipal;
import dev.biribiri.elysium.graph.AccountEndorsements;
import dev.biribiri.elysium.graph.FollowEntry;
import io.swagger.v3.oas.annotations.ExternalDocumentation;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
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
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Mastodon's lists of the accounts the user endorses, and of those any account does. {@link AccountsController} endorses
 * them.
 */
@RestController
@Tag(name = "Endorsements", description = """
        The accounts people endorse. Accounts are endorsed through the accounts API.""",
        externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "endorsements/"))
public class EndorsementsController {

    private static final String PATH = "/api/v1/endorsements";

    private static final String PAGING = """
            Differences from Mastodon: pages are by when each endorsement was made, and the cursors are the \
            IDs in the `Link` header, not account IDs. Suspended and deleted accounts are excluded.

            """;

    private static final String LIMIT =
            "Maximum number of results. Values outside 1 to " + PageLimits.MAX_ACCOUNTS + " are clamped to them.";

    private final ActorService actors;
    private final AccountEndorsements endorsements;
    private final AccountResponses accounts;
    private final InstanceProperties instance;

    EndorsementsController(ActorService actors, AccountEndorsements endorsements, AccountResponses accounts,
                           InstanceProperties instance) {
        this.actors = actors;
        this.endorsements = endorsements;
        this.accounts = accounts;
        this.instance = instance;
    }

    @GetMapping(PATH)
    @PreAuthorize("hasAuthority('SCOPE_read:accounts')")
    @Operation(
            operationId = "getEndorsements",
            summary = "List the accounts the user endorses",
            description = PAGING + ApiDocs.NEEDS_USER,
            externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "endorsements/#get"),
            parameters = {
                    @Parameter(name = "limit", description = LIMIT,
                            schema = @Schema(type = "integer", defaultValue = "" + PageLimits.ACCOUNTS))
            },
            responses = {
                    @ApiResponse(responseCode = "200", description = "The accounts, most recently endorsed first."),
                    @ApiResponse(responseCode = "422", description = "A cursor is not a UUID, or the token has no user.")
            })
    public ResponseEntity<List<AccountResponse>> list(
            @AuthenticationPrincipal TokenPrincipal token,
            @RequestParam(required = false) String limit,
            @RequestParam(name = "max_id", required = false) String maxId,
            @RequestParam(name = "since_id", required = false) String sinceId,
            @RequestParam(name = "min_id", required = false) String minId) {
        var viewer = token.actorId().orElseThrow(InvalidRequestException::requiresUser);
        return page(PATH, viewer, RequestParameters.accountPage(limit, maxId, sinceId, minId));
    }

    /**
     * An account that hides its endorsements gets an empty list for anyone but itself, as hidden follows do.
     */
    @GetMapping("/api/v1/accounts/{id}/endorsements")
    @PreAuthorize("isAnonymous() or hasAuthority('SCOPE_read:accounts')")
    @Operation(
            operationId = "getAccountEndorsements",
            summary = "List the accounts an account endorses",
            description = PAGING + """
                    If the account hides its endorsements, anyone else gets an empty list. Unlike on Mastodon, an \
                    account that hides who it follows hides these too, unless its owner chose otherwise. An account \
                    on another server gets an empty list, since endorsements aren't sent between servers. A suspended \
                    account gets 404.""",
            externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "accounts/#endorsements"),
            parameters = {
                    @Parameter(name = "limit", description = LIMIT,
                            schema = @Schema(type = "integer", defaultValue = "" + PageLimits.ACCOUNTS))
            },
            responses = {
                    @ApiResponse(responseCode = "200", description = "The accounts, most recently endorsed first."),
                    @ApiResponse(responseCode = "404", description = ApiDocs.NOT_FOUND),
                    @ApiResponse(responseCode = "422", description = "A cursor is not a UUID.")
            })
    public ResponseEntity<List<AccountResponse>> forAccount(
            @AuthenticationPrincipal @Nullable TokenPrincipal token,
            @Parameter(description = ApiDocs.ID) @PathVariable String id,
            @RequestParam(required = false) String limit,
            @RequestParam(name = "max_id", required = false) String maxId,
            @RequestParam(name = "since_id", required = false) String sinceId,
            @RequestParam(name = "min_id", required = false) String minId) {
        var account = RequestParameters.uuid(id)
                .flatMap(actors::findById)
                .filter(Actor::isActive)
                .orElseThrow(RecordNotFoundException::new);
        var page = RequestParameters.accountPage(limit, maxId, sinceId, minId);
        var isOwner = RequestParameters.viewer(token).filter(account.id()::equals).isPresent();
        if (!isOwner && actors.hidesEndorsements(account.id())) {
            return ResponseEntity.ok(List.of());
        }
        return page("/api/v1/accounts/" + account.id() + "/endorsements", account.id(), page);
    }

    private ResponseEntity<List<AccountResponse>> page(String path, UUID accountId, IdPage page) {
        var entries = endorsements.endorsed(accountId, page);
        var found = actors.findByIds(entries.stream().map(FollowEntry::actorId).toList()).stream()
                .collect(Collectors.toMap(Actor::id, Function.identity()));
        var listed = entries.stream().map(FollowEntry::actorId).filter(found::containsKey).map(found::get).toList();
        var response = ResponseEntity.ok();
        PageLinks.addTo(response, instance, path, Map.of(), page.limit(),
                entries.stream().map(FollowEntry::followId).toList());
        return response.body(accounts.build(listed));
    }
}
