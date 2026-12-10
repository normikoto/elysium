package dev.biribiri.elysium.api.web;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import io.swagger.v3.oas.annotations.media.Schema;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

/**
 * A trending status as admins review it, with Mastodon's admin fields.
 */
@Schema(name = "AdminTrendStatus", description = "Mastodon's Status entity, with what admins need to review it.")
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
record AdminTrendStatusResponse(
        @JsonUnwrapped StatusResponse status,
        @Schema(description = "Whether the status can appear in trends.")
        boolean trendable,
        @Schema(description = "Whether the status is waiting for an admin to approve it before it can trend.")
        boolean requiresReview) {
}
