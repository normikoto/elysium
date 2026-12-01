package dev.biribiri.elysium.content;

import org.jspecify.annotations.Nullable;

/**
 * A remote status's text in a language other than its own, from its {@code contentMap}.
 *
 * @param language    a language code, other than the status's own
 * @param content     HTML, which hasn't been sanitized yet
 * @param spoilerText HTML, which is reduced to plain text, or null if it has none
 */
public record RemoteTranslation(String language, String content, @Nullable String spoilerText) {
}
