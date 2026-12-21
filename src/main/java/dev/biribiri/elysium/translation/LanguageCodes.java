package dev.biribiri.elysium.translation;

import org.jspecify.annotations.Nullable;

import java.util.Collection;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * Compares language codes. Posts, apps, and providers each name languages their own way, such as {@code pt} or
 * {@code pt-BR}, and {@code zh-CN} or {@code zh-Hans}.
 */
public final class LanguageCodes {

    private static final String SIMPLIFIED = "hans";
    private static final String TRADITIONAL = "hant";

    private LanguageCodes() {
    }

    /**
     * Finds the code that names a language best: the same code, or else the same language in the same script, or else the
     * same language in any form.
     *
     * @return one of the codes as it was given, or empty if none is this language
     */
    public static Optional<String> find(Collection<String> codes, String wanted) {
        return first(codes, wanted::equalsIgnoreCase)
                .or(() -> first(codes, code -> same(code, wanted)))
                .or(() -> first(codes, code -> primary(code).equals(primary(wanted))));
    }

    /**
     * Whether there's nothing to translate between two languages. Regional forms count as the same language, but
     * simplified and traditional Chinese don't.
     */
    public static boolean same(String first, String second) {
        return primary(first).equals(primary(second)) && script(first).equals(script(second));
    }

    /**
     * Writes a code the usual way, such as {@code zh-Hant} for {@code ZH-HANT}.
     */
    static String normalize(String code) {
        var tag = Locale.forLanguageTag(code.replace('_', '-')).toLanguageTag();
        return tag.equals(Translator.UNKNOWN_LANGUAGE) ? code.toLowerCase(Locale.ROOT) : tag;
    }

    private static Optional<String> first(Collection<String> codes, Predicate<String> matches) {
        return codes.stream().filter(matches).findFirst();
    }

    private static String primary(String code) {
        var primary = subtags(code)[0];
        // Norwegian posts are usually marked no, which providers call nb.
        return primary.equals("nb") ? "no" : primary;
    }

    /**
     * Only Chinese is told apart by script, and its regions imply one. No region is taken as simplified, as providers do.
     */
    private static String script(String code) {
        var subtags = subtags(code);
        if (!subtags[0].equals("zh")) {
            return "";
        }
        for (var i = 1; i < subtags.length; i++) {
            var script = scriptOf(subtags[i]);
            if (script != null) {
                return script;
            }
        }
        return SIMPLIFIED;
    }

    private static @Nullable String scriptOf(String subtag) {
        return switch (subtag) {
            case SIMPLIFIED, "cn", "sg" -> SIMPLIFIED;
            case TRADITIONAL, "tw", "hk", "mo" -> TRADITIONAL;
            default -> null;
        };
    }

    private static String[] subtags(String code) {
        return code.toLowerCase(Locale.ROOT).split("[-_]", -1);
    }
}
