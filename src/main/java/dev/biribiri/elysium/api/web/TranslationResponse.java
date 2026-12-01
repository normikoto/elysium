package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.content.MediaAttachment;
import dev.biribiri.elysium.content.Poll;
import dev.biribiri.elysium.content.StatusTranslation;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

import java.util.List;
import java.util.Objects;

/**
 * Mastodon's Translation entity, for text the status's author or server gave in another language.
 *
 * @param detectedSourceLanguage the status's own language
 * @param language               the language this is in, which Mastodon doesn't send
 */
@Schema(name = "Translation", description = """
        Mastodon's Translation entity. The poll's options and the attachments' descriptions are the status's own, since \
        only its text and content warning come in other languages. `language` isn't in Mastodon.""")
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
record TranslationResponse(
        String content,
        String spoilerText,
        @Nullable PollTranslation poll,
        List<AttachmentTranslation> mediaAttachments,
        String detectedSourceLanguage,
        String language,
        String provider) {

    @Schema(name = "TranslationPoll")
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record PollTranslation(String id, List<OptionTranslation> options) {
    }

    @Schema(name = "TranslationPollOption")
    record OptionTranslation(String title) {
    }

    @Schema(name = "TranslationAttachment")
    record AttachmentTranslation(String id, String description) {
    }

    /**
     * @param spoilerText    the status's own content warning, which is given for a translation that has none, so that it
     *                       isn't lost in any language
     * @param sourceLanguage the status's own language
     * @param provider       who the text is from, which is the status's server
     */
    static TranslationResponse of(StatusTranslation translation, String spoilerText, String sourceLanguage,
                                  @Nullable Poll poll, List<MediaAttachment> media, String provider) {
        return new TranslationResponse(
                translation.content(),
                translation.spoilerText().isEmpty() ? spoilerText : translation.spoilerText(),
                poll == null ? null : new PollTranslation(poll.statusId().toString(),
                        poll.options().stream().map(option -> new OptionTranslation(option.title())).toList()),
                media.stream()
                        .map(attachment -> new AttachmentTranslation(attachment.id().toString(),
                                Objects.requireNonNullElse(attachment.description(), "")))
                        .toList(),
                sourceLanguage,
                translation.language(),
                provider);
    }
}
