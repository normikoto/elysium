package dev.biribiri.elysium.api.web;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

/**
 * An account in the list of those the user has muted, with when the mute ends, as Mastodon adds.
 *
 * @param muteExpiresAt when the mute ends, or null if it doesn't
 */
@Schema(name = "MutedAccount", description = "Mastodon's Account entity, with `mute_expires_at`.")
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
record MutedAccountResponse(
        @JsonUnwrapped AccountResponse account,
        @Schema(description = "When the mute ends, or null if it doesn't.")
        @Nullable String muteExpiresAt) {
}
