package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.content.Status;
import io.swagger.v3.oas.annotations.media.Schema;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

/**
 * Mastodon's StatusSource entity, which clients fill an edit form with.
 */
@Schema(name = "StatusSource", description = "Mastodon's StatusSource entity: what the author wrote, for editing it.")
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
record StatusSourceResponse(
        String id,
        String text,
        String spoilerText,
        @Schema(allowableValues = {"text/plain", "text/markdown"}, description = """
                What the text is written in, as glitch-soc and Pleroma give it. Mastodon doesn't send this.""")
        String contentType) {

    static StatusSourceResponse from(Status status) {
        return new StatusSourceResponse(
                status.id().toString(), status.text(), status.spoilerText(), status.contentType().value());
    }
}
