package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.moderation.CanonicalEmailBlock;
import io.swagger.v3.oas.annotations.media.Schema;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

/**
 * Mastodon's Admin::CanonicalEmailBlock entity.
 */
@Schema(name = "AdminCanonicalEmailBlock", description = "Mastodon's Admin::CanonicalEmailBlock entity.")
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
record CanonicalEmailBlockResponse(
        String id,
        @Schema(description = "The SHA-256 hash of the canonical address, in hexadecimal.") String canonicalEmailHash) {

    static CanonicalEmailBlockResponse from(CanonicalEmailBlock block) {
        return new CanonicalEmailBlockResponse(block.id().toString(), block.emailHash());
    }
}
