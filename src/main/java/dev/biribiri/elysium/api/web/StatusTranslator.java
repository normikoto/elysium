package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.content.MediaAttachment;
import dev.biribiri.elysium.content.Poll;
import dev.biribiri.elysium.content.Status;
import dev.biribiri.elysium.translation.Translator;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Machine translates statuses, and decides which ones may be. The provider is a third party, so it only gets what
 * anyone could already read.
 */
@Component
class StatusTranslator {

    private final Translator translator;

    StatusTranslator(Translator translator) {
        this.translator = translator;
    }

    /**
     * Whether to offer to translate a status. This never waits for the provider.
     */
    boolean canTranslate(Status status, @Nullable Poll poll, List<MediaAttachment> media) {
        return translator.canTranslateFrom(status.language()) && accepts(status, poll, media);
    }

    /**
     * Whether a status may be sent to the provider, and has something to translate, whatever its language.
     */
    boolean accepts(Status status, @Nullable Poll poll, List<MediaAttachment> media) {
        return translator.isEnabled() && !status.isReblog() && status.visibility().isOpen() && !status.localOnly()
                && Translator.accepts(status.content(), texts(status, poll, media));
    }

    boolean supports(Status status, String language) {
        return translator.supports(status.language(), language);
    }

    /**
     * @param status one that this {@linkplain #accepts accepts}, whose language and the one wanted are
     *               {@linkplain #supports supported}
     */
    TranslationResponse translate(
            UUID viewer, Status status, @Nullable Poll poll, List<MediaAttachment> media, String language) {
        if (!accepts(status, poll, media)) {
            throw new ForbiddenActionException();
        }
        var translation = translator.translate(
                viewer, status.content(), texts(status, poll, media), status.language(), language);
        var texts = translation.texts();
        var options = poll == null ? 0 : poll.options().size();
        return TranslationResponse.of(translation, texts.getFirst(), poll, texts.subList(1, 1 + options),
                media, texts.subList(1 + options, texts.size()));
    }

    /**
     * The content warning, then the poll's options, then the attachments' descriptions.
     */
    private static List<String> texts(Status status, @Nullable Poll poll, List<MediaAttachment> media) {
        var texts = new ArrayList<String>();
        texts.add(status.spoilerText());
        if (poll != null) {
            poll.options().forEach(option -> texts.add(option.title()));
        }
        media.forEach(attachment -> texts.add(Objects.requireNonNullElse(attachment.description(), "")));
        return texts;
    }
}
