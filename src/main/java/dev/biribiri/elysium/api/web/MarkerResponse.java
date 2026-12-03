package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.timeline.Marker;
import io.swagger.v3.oas.annotations.media.Schema;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

/**
 * Mastodon's Marker entity.
 */
@Schema(name = "Marker")
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
record MarkerResponse(String lastReadId, int version,
                      String updatedAt) {
    static MarkerResponse from(Marker marker) {
        return new MarkerResponse(marker.lastReadId().toString(), marker.version(), ApiTimestamps.format(marker.updatedAt()));
    }
}
