package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.graph.FollowSeverance;
import io.swagger.v3.oas.annotations.media.Schema;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

/**
 * Mastodon's RelationshipSeveranceEvent entity.
 */
@Schema(name = "RelationshipSeveranceEvent")
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
record SeveranceEventResponse(
        String id,
        @Schema(description = "`domain_block`, `user_domain_block`, or `account_suspension`.")
        String type,
        @Schema(description = "Always true, because which accounts the follows were with isn't kept.")
        boolean purged,
        @Schema(description = "The blocked domain, or the suspended account's address.")
        String targetName,
        int followersCount,
        int followingCount,
        String createdAt) {

    static SeveranceEventResponse from(FollowSeverance severance) {
        return new SeveranceEventResponse(severance.id().toString(), severance.cause().value(), true,
                severance.targetName(), severance.followersCount(), severance.followingCount(),
                ApiTimestamps.format(severance.createdAt()));
    }
}
