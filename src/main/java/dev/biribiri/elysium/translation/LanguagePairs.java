package dev.biribiri.elysium.translation;

import org.jspecify.annotations.Nullable;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Which languages a provider translates into which, by the codes that apps use. Apps look for their own language in the
 * list by its exact code, so a language is listed under each code it's commonly given.
 */
final class LanguagePairs {

    /**
     * Codes that providers may only have a more specific one for, with the one to use, best first.
     */
    private static final Map<String, List<String>> ALIASES = Map.of(
            "en", List.of("en-US", "en-GB"),
            "pt", List.of("pt-BR", "pt-PT"),
            "zh", List.of("zh-Hans"),
            "zh-CN", List.of("zh-Hans", "zh"),
            "zh-TW", List.of("zh-Hant"),
            "no", List.of("nb"));

    /**
     * By source, with {@value Translator#UNKNOWN_LANGUAGE} for text whose language isn't known. The targets are the
     * provider's own codes, by the codes to list.
     */
    private final Map<String, Map<String, String>> targets = new LinkedHashMap<>();
    private final Map<String, String> sources = new LinkedHashMap<>();

    /**
     * @param provided the languages each language can be translated into, all in the provider's own codes
     */
    LanguagePairs(Map<String, List<String>> provided) {
        var any = new LinkedHashMap<String, String>();
        provided.forEach((source, into) -> {
            var code = LanguageCodes.normalize(source);
            var listed = withAliases(into);
            any.putAll(listed);
            listed.keySet().removeIf(target -> LanguageCodes.same(target, code));
            if (listed.isEmpty()) {
                return;
            }
            sources.put(code, source);
            targets.put(code, listed);
        });
        ALIASES.forEach((alias, preferred) -> {
            if (!targets.containsKey(alias)) {
                preferred.stream().filter(targets::containsKey).findFirst().ifPresent(code -> {
                    sources.put(alias, Objects.requireNonNull(sources.get(code)));
                    targets.put(alias, Objects.requireNonNull(targets.get(code)));
                });
            }
        });
        targets.put(Translator.UNKNOWN_LANGUAGE, any);
    }

    private static Map<String, String> withAliases(Collection<String> provided) {
        var listed = new LinkedHashMap<String, String>();
        provided.forEach(target -> listed.put(LanguageCodes.normalize(target), target));
        ALIASES.forEach((alias, preferred) -> preferred.stream()
                .map(listed::get)
                .filter(Objects::nonNull)
                .findFirst()
                .ifPresent(target -> listed.putIfAbsent(alias, target)));
        return listed;
    }

    Map<String, List<String>> list() {
        var list = new LinkedHashMap<String, List<String>>();
        targets.forEach((source, into) -> list.put(source, into.keySet().stream().sorted().toList()));
        return list;
    }

    boolean hasSource(@Nullable String source) {
        return findSource(source).isPresent();
    }

    Optional<Pair> find(@Nullable String source, String target) {
        if (source != null && LanguageCodes.same(source, target)) {
            return Optional.empty();
        }
        return findSource(source).flatMap(from -> {
            var into = Objects.requireNonNull(targets.get(from));
            return LanguageCodes.find(into.keySet(), target)
                    .map(code -> new Pair(sources.get(from), code, Objects.requireNonNull(into.get(code))));
        });
    }

    private Optional<String> findSource(@Nullable String source) {
        // Some posts say outright that their language isn't known, rather than leaving it out.
        return source == null || source.equalsIgnoreCase(Translator.UNKNOWN_LANGUAGE)
                ? Optional.of(Translator.UNKNOWN_LANGUAGE) : LanguageCodes.find(sources.keySet(), source);
    }

    /**
     * @param source         the provider's code, or null if it has to detect the language
     * @param target         the code to give apps
     * @param providerTarget the provider's code for the same language
     */
    record Pair(@Nullable String source, String target, String providerTarget) {
    }
}
