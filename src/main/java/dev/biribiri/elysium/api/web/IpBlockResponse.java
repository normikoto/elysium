package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.moderation.IpBlock;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

/**
 * Mastodon's Admin::IpBlock entity.
 */
@Schema(name = "AdminIpBlock", description = "Mastodon's Admin::IpBlock entity.")
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
record IpBlockResponse(
        String id,
        @Schema(description = "The range in CIDR notation, even for a single address.", example = "192.0.2.1/32")
        String ip,
        @Schema(allowableValues = {"sign_up_requires_approval", "sign_up_block", "no_access"})
        String severity,
        @Schema(description = "A note for admins, which is empty if there's none.") String comment,
        String createdAt,
        @Schema(description = "When the block stops applying, or null for never.") @Nullable String expiresAt) {

    static IpBlockResponse from(IpBlock block) {
        return new IpBlockResponse(
                block.id().toString(),
                block.range().toString(),
                block.severity().value(),
                block.comment(),
                ApiTimestamps.format(block.createdAt()),
                block.expiresAt() == null ? null : ApiTimestamps.format(block.expiresAt()));
    }
}
