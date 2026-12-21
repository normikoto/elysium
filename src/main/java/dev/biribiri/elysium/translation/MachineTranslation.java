package dev.biribiri.elysium.translation;

import java.util.List;

/**
 * What a provider made of some text.
 *
 * @param html           sanitized HTML, so it's safe to show as is
 * @param texts          the plain texts, in the order they were given
 * @param sourceLanguage the language it was translated from, which the provider detected if none was given, or
 *                       {@value Translator#UNKNOWN_LANGUAGE} if it couldn't
 * @param language       the language this is in
 * @param provider       the provider's name, as Mastodon gives it
 */
public record MachineTranslation(
        String html, List<String> texts, String sourceLanguage, String language, String provider) {

    public MachineTranslation {
        texts = List.copyOf(texts);
    }
}
