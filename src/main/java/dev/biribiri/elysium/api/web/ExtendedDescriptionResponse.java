package dev.biribiri.elysium.api.web;

import io.swagger.v3.oas.annotations.media.Schema;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

/**
 * Mastodon's ExtendedDescription entity.
 */
@Schema(name = "ExtendedDescription")
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
record ExtendedDescriptionResponse(
        @Schema(format = "date-time", requiredMode = Schema.RequiredMode.REQUIRED,
                description = "When the description was last changed, or when it was initialized.")
        String updatedAt,
        @Schema(description = "The rendered HTML, or an empty string if there is no description.")
        String content) {
}
