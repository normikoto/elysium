package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.content.MediaAttachment;
import dev.biribiri.elysium.content.Poll;
import dev.biribiri.elysium.content.StatusTranslation;
import dev.biribiri.elysium.translation.MachineTranslation;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

import java.util.List;
import java.util.Objects;
import java.util.stream.IntStream;

/**
 * Mastodon's Translation entity, for text in another language that the status's author or server gave, or that the
 * server's translation service made.
 *
 * @param detectedSourceLanguage the language it was translated from
 * @param language               the language this is in, which Mastodon doesn't send
 */
@Schema(name = "Translation", description = """
        Mastodon's Translation entity. In a translation by the status's author, the poll's options and the attachments' \
        descriptions are the status's own. `language` isn't in Mastodon.""")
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
                poll == null ? null : poll(poll, poll.options().stream().map(Poll.Option::title).toList()),
                media(media, media.stream()
                        .map(attachment -> Objects.requireNonNullElse(attachment.description(), "")).toList()),
                sourceLanguage,
                translation.language(),
                provider);
    }

    /**
     * @param options      the poll's options in the language
     * @param descriptions each attachment's description in the language, which is empty if it has none
     */
    static TranslationResponse of(MachineTranslation translation, String spoilerText, @Nullable Poll poll,
                                  List<String> options, List<MediaAttachment> media, List<String> descriptions) {
        return new TranslationResponse(
                translation.html(),
                spoilerText,
                poll == null ? null : poll(poll, options),
                media(media, descriptions),
                translation.sourceLanguage(),
                translation.language(),
                translation.provider());
    }

    private static PollTranslation poll(Poll poll, List<String> options) {
        return new PollTranslation(poll.statusId().toString(), options.stream().map(OptionTranslation::new).toList());
    }

    private static List<AttachmentTranslation> media(List<MediaAttachment> media, List<String> descriptions) {
        return IntStream.range(0, media.size())
                .mapToObj(i -> new AttachmentTranslation(media.get(i).id().toString(), descriptions.get(i)))
                .toList();
    }
}
