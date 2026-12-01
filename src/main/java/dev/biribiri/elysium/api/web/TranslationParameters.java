package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.content.NewTranslation;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;
import org.springframework.util.MultiValueMap;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Reads a status's {@code translations}, which aren't in Mastodon: an object of its text in other languages, keyed by
 * language code, such as {@code {"fr": {"status": "Bonjour"}}}. A form sends them as {@code translations[fr][status]}.
 */
final class TranslationParameters {

    private static final Pattern FORM_NAME = Pattern.compile("translations\\[([^\\[\\]]+)]\\[(\\w+)]");

    private TranslationParameters() {
    }

    /**
     * Only documents the body, which is read by hand.
     */
    @Schema(name = "NewTranslation")
    record Body(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = """
                    The text in this language, written as the status's is.""")
            String status,
            @Schema(description = "The content warning in this language. Missing means none.")
            String spoiler_text) {
    }

    /**
     * @return whether a form field is one of the translations, which {@link #fromForm} gathers
     */
    static boolean isTranslation(String name) {
        return FORM_NAME.matcher(name).matches();
    }

    /**
     * @return the translations as JSON would have them, or null if the form has none
     */
    static @Nullable Map<String, Map<String, Object>> fromForm(MultiValueMap<String, String> form) {
        var translations = new LinkedHashMap<String, Map<String, Object>>();
        form.forEach((name, values) -> {
            var matcher = FORM_NAME.matcher(name);
            if (matcher.matches() && !values.isEmpty()) {
                translations.computeIfAbsent(matcher.group(1), language -> new LinkedHashMap<>())
                        .put(matcher.group(2), values.getFirst());
            }
        });
        return translations.isEmpty() ? null : translations;
    }

    /**
     * @param value the {@code translations} parameter
     * @return the translations, in the order they were given, or null if it's missing. Empty means none
     */
    static @Nullable List<NewTranslation> read(@Nullable Object value) {
        return switch (value) {
            case null -> null;
            case String string when string.isEmpty() -> List.of();
            case Map<?, ?> map -> {
                var translations = new ArrayList<NewTranslation>();
                for (var entry : map.entrySet()) {
                    if (!(entry.getValue() instanceof Map<?, ?> fields)) {
                        throw invalid();
                    }
                    @SuppressWarnings("unchecked")
                    var values = (Map<String, ?>) fields;
                    translations.add(new NewTranslation(String.valueOf(entry.getKey()),
                            RequestParameters.string(values, "status"),
                            RequestParameters.string(values, "spoiler_text")));
                }
                yield translations;
            }
            default -> throw invalid();
        };
    }

    private static InvalidRequestException invalid() {
        return new InvalidRequestException(
                "Validation failed: translations must be an object of objects with status and spoiler_text");
    }
}
