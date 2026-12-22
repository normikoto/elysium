package dev.biribiri.elysium.api.web;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

/**
 * An account in the list of those the user blocks, with when the block ends, as Pleroma adds.
 *
 * @param blockExpiresAt when the block ends, or null if it doesn't
 */
@Schema(name = "BlockedAccount", description = "Mastodon's Account entity, with Pleroma's `block_expires_at`.")
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
record BlockedAccountResponse(
        @JsonUnwrapped AccountResponse account,
        @Schema(description = "When the block ends, or null if it doesn't.")
        @Nullable String blockExpiresAt) {
}
