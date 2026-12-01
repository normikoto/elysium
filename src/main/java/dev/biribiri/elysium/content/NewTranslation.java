package dev.biribiri.elysium.content;

import org.jspecify.annotations.Nullable;

/**
 * An author's text for a status in a language other than its own, which is written in the same {@link ContentType}.
 *
 * @param language    a language code, other than the status's own
 * @param spoilerText the content warning, or null or blank for none
 */
public record NewTranslation(String language, @Nullable String text, @Nullable String spoilerText) {
}
