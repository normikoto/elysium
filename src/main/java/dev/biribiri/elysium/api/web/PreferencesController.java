package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.auth.TokenPrincipal;
import dev.biribiri.elysium.content.PostingDefaults;
import dev.biribiri.elysium.content.ReadingPreferences;
import io.swagger.v3.oas.annotations.ExternalDocumentation;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Mastodon's preferences, which clients read to set up a new post and to decide what to show.
 */
@RestController
@Tag(name = "Preferences", description = "The user's posting and reading defaults.",
        externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "preferences/"))
public class PreferencesController {

    private final ActorService actors;
    private final PostingDefaults postingDefaults;
    private final ReadingPreferences readingPreferences;

    PreferencesController(
            ActorService actors, PostingDefaults postingDefaults, ReadingPreferences readingPreferences) {
        this.actors = actors;
        this.postingDefaults = postingDefaults;
        this.readingPreferences = readingPreferences;
    }

    @GetMapping("/api/v1/preferences")
    @PreAuthorize("hasAuthority('SCOPE_read:accounts')")
    @Operation(
            operationId = "getPreferences",
            summary = "View the user's preferences",
            description = """
                    Differences from Mastodon: `posting:default:visibility`, `posting:default:language`, \
                    `posting:default:quote_policy`, and `posting:default:sensitive` can be changed through \
                    `source[privacy]`, `source[language]`, `source[quote_policy]`, and `source[sensitive]` in \
                    `update_credentials`. `posting:default:sensitive` marks media \
                    sensitive whatever the client asks for, rather than only being a default. \
                    `reading:expand:media` and `reading:expand:spoilers` are changed on the server's settings page, \
                    as on Mastodon. `reading:autoplay:gifs` is always false.

                    """ + ApiDocs.NEEDS_USER,
            externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "preferences/#get"),
            responses = {
                    @ApiResponse(responseCode = "200", description = "The user's preferences."),
                    @ApiResponse(responseCode = "422", description = "The token does not identify a user.")
            })
    public ResponseEntity<PreferencesResponse> get(@AuthenticationPrincipal TokenPrincipal token) {
        var actorId = token.actorId().orElseThrow(InvalidRequestException::requiresUser);
        return ResponseEntity.of(actors.findLocalById(actorId)
                .map(actor -> PreferencesResponse.from(postingDefaults.visibility(actor.id()),
                        postingDefaults.language(actor.id()),
                        postingDefaults.quotePolicy(actor.id()), postingDefaults.sensitive(actor.id()),
                        readingPreferences.find(actor.id()))));
    }
}
