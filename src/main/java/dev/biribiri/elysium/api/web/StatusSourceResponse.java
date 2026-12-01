package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.content.Status;
import dev.biribiri.elysium.content.StatusTranslation;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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
        String contentType,
        @Schema(nullable = true, description = "Not in Mastodon. The status's language, or null if it has none.")
        @Nullable String language,
        @Schema(description = """
                Not in Mastodon. The status's text in other languages, keyed by language code, in the order they're \
                sent in.""")
        Map<String, TranslationSource> translations) {

    /**
     * What the author wrote in one of the status's other languages.
     */
    @Schema(name = "TranslationSource")
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record TranslationSource(String text, String spoilerText) {
    }

    static StatusSourceResponse from(Status status, List<StatusTranslation> translations) {
        var sources = new LinkedHashMap<String, TranslationSource>();
        translations.forEach(translation -> sources.put(
                translation.language(), new TranslationSource(translation.text(), translation.spoilerText())));
        return new StatusSourceResponse(status.id().toString(), status.text(), status.spoilerText(),
                status.contentType().value(), status.language(), sources);
    }
}
