package dev.biribiri.elysium.api.web;

import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

@Schema(name = "ExtendedDescription")
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
record ExtendedDescriptionResponse(
        @Schema(format = "date-time", nullable = true, description = "When the description was last changed.")
        @Nullable String updatedAt,
        @Schema(description = "The rendered HTML, or an empty string if there is no description.")
        String content) {
}
