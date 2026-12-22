package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.actor.Actor;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.actor.InstanceProperties;
import dev.biribiri.elysium.auth.TokenPrincipal;
import dev.biribiri.elysium.graph.BlockService;
import dev.biribiri.elysium.graph.FollowEntry;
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

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Mastodon's list of the accounts the user blocks. {@link AccountsController} blocks and unblocks them.
 */
@RestController
@RequestMapping(BlocksController.PATH)
@Tag(name = "Blocks", description = "The accounts the user blocks. Accounts are blocked through the accounts API.",
        externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "blocks/"))
public class BlocksController {

    static final String PATH = "/api/v1/blocks";

    private final ActorService actors;
    private final BlockService blocks;
    private final AccountResponses accounts;
    private final InstanceProperties instance;

    BlocksController(ActorService actors, BlockService blocks, AccountResponses accounts, InstanceProperties instance) {
        this.actors = actors;
        this.blocks = blocks;
        this.accounts = accounts;
        this.instance = instance;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('SCOPE_read:blocks')")
    @Operation(
            operationId = "getBlocks",
            summary = "List the accounts the user blocks",
            description = """
                    Differences from Mastodon: pages are by when each block was made, and the cursors are the IDs \
                    in the `Link` header. `max_id` also accepts a listed account's ID. Expired blocks, \
                    and suspended and deleted accounts, are excluded. Each account has Pleroma's `block_expires_at`.

                    """ + ApiDocs.NEEDS_USER,
            externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "blocks/#get"),
            parameters = {
                    @Parameter(name = "limit", description = "Maximum number of results. Values outside 1 to "
                            + PageLimits.MAX_ACCOUNTS + " are clamped to them.",
                            schema = @Schema(type = "integer", defaultValue = "" + PageLimits.ACCOUNTS))
            },
            responses = {
                    @ApiResponse(responseCode = "200", description = "The accounts, most recent block first."),
                    @ApiResponse(responseCode = "422", description = "A cursor is not a UUID, or the token has no user.")
            })
    public ResponseEntity<List<BlockedAccountResponse>> list(
            @AuthenticationPrincipal TokenPrincipal token,
            @Parameter(description = ApiDocs.WITH_RELATIONSHIPS)
            @RequestParam(name = "with_relationships", required = false) String withRelationships,
            @RequestParam(required = false) String limit,
            @RequestParam(name = "max_id", required = false) String maxId,
            @RequestParam(name = "since_id", required = false) String sinceId,
            @RequestParam(name = "min_id", required = false) String minId) {
        var viewer = token.actorId().orElseThrow(InvalidRequestException::requiresUser);
        var page = RequestParameters.accountPage(limit, maxId, sinceId, minId);
        var entries = blocks.blocked(viewer, page);
        var found = actors.findByIds(entries.stream().map(FollowEntry::actorId).toList()).stream()
                .collect(Collectors.toMap(Actor::id, Function.identity()));
        var relationshipViewer = RequestParameters.relationshipViewer(token, withRelationships);
        var listed = entries.stream().map(FollowEntry::actorId).filter(found::containsKey).map(found::get).toList();
        var expiries = blocks.expiries(viewer, listed.stream().map(Actor::id).toList());
        var built = accounts.build(listed, relationshipViewer);
        var body = new ArrayList<BlockedAccountResponse>();
        for (var i = 0; i < listed.size(); i++) {
            var expiry = expiries.get(listed.get(i).id());
            body.add(new BlockedAccountResponse(built.get(i), expiry == null ? null : ApiTimestamps.format(expiry)));
        }
        var response = ResponseEntity.ok();
        PageLinks.addTo(response, instance, PATH,
                relationshipViewer.isPresent() ? Map.of("with_relationships", "true") : Map.of(), page.limit(),
                entries.stream().map(FollowEntry::followId).toList());
        return response.body(body);
    }
}
