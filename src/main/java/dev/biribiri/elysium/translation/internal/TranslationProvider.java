package dev.biribiri.elysium.translation.internal;

import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/**
 * A service that translates HTML. Calls block until it answers, so they mustn't be made inside a database transaction.
 * None of the exceptions' messages contain the API key or the text.
 */
public interface TranslationProvider extends AutoCloseable {

    /**
     * What Mastodon calls it, which some apps show or recognize.
     */
    String name();

    /**
     * @return the languages each language can be translated into, all in the provider's own codes
     */
    Map<String, List<String>> languages() throws IOException;

    /**
     * Leaves alone what's inside an element with {@code translate="no"}.
     *
     * @param source one of the provider's own codes, or null to detect it
     * @param target one of the provider's own codes
     */
    Result translate(List<String> html, @Nullable String source, String target) throws IOException;

    @Override
    void close() throws IOException;

    /**
     * @param html           one for each that was given, in the same order. It isn't safe to show until it's sanitized
     * @param sourceLanguage the language the provider detected, or null if it didn't say
     */
    record Result(List<String> html, @Nullable String sourceLanguage) {
    }
}
