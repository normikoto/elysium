package dev.biribiri.elysium.api.web;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import io.swagger.v3.oas.annotations.media.Schema;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

/**
 * A trending link as admins review it, with Mastodon's admin fields.
 */
@Schema(name = "AdminTrendLink", description = """
        A trending link with what admins need to review it. `id` is the link's URL in URL-safe Base64 without \
        padding, as links have no other ID here.""")
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
record AdminTrendLinkResponse(
        @JsonUnwrapped TrendLinkResponse link,
        String id,
        @Schema(description = "Whether the link can appear in trends.")
        boolean trendable,
        @Schema(description = "Whether the link is waiting for an admin to approve it before it can trend.")
        boolean requiresReview) {
}
