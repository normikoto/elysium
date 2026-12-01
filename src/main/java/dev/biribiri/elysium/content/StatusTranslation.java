package dev.biribiri.elysium.content;

/**
 * A status's text in a language other than its own, written by its author or sent with it by its server.
 *
 * @param language    a language code, other than the status's own
 * @param text        the source text, as {@link Status#text} has it
 * @param content     sanitized HTML, as {@link Status#content} has it
 * @param spoilerText the content warning, or empty if it has none
 */
public record StatusTranslation(String language, String text, String content, String spoilerText) {
}
