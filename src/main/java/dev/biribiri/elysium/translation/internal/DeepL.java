package dev.biribiri.elysium.translation.internal;

import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * DeepL's API, either plan.
 */
public class DeepL implements TranslationProvider {

    private static final String FREE_KEY_SUFFIX = ":fx";

    private final ProviderHttpClient http;
    private final URI base;
    private final Map<String, String> headers;

    public DeepL(ProviderHttpClient http, String apiKey) {
        this(http, apiKey, host(apiKey));
    }

    DeepL(ProviderHttpClient http, String apiKey, URI base) {
        this.http = http;
        this.base = base;
        this.headers = Map.of("Authorization", "DeepL-Auth-Key " + apiKey);
    }

    /**
     * Each plan's keys only work on its own host.
     */
    static URI host(String apiKey) {
        return URI.create(apiKey.endsWith(FREE_KEY_SUFFIX) ? "https://api-free.deepl.com" : "https://api.deepl.com");
    }

    @Override
    public String name() {
        return "DeepL.com";
    }

    @Override
    public Map<String, List<String>> languages() throws IOException {
        var response = http.get(base.resolve("/v3/languages?resource=translate_text"), headers);
        var sources = new ArrayList<String>();
        var targets = new ArrayList<String>();
        for (var language : response) {
            var code = language.path("lang").asString("");
            if (code.isEmpty()) {
                continue;
            }
            if (language.path("usable_as_source").asBoolean(false)) {
                sources.add(code);
            }
            if (language.path("usable_as_target").asBoolean(false)) {
                targets.add(code);
            }
        }
        if (sources.isEmpty() || targets.isEmpty()) {
            throw new IOException("DeepL listed no languages");
        }
        var languages = new LinkedHashMap<String, List<String>>();
        // DeepL gives text back unchanged when it's asked for another form of the same language, such as traditional
        // Chinese from simplified.
        sources.forEach(source -> languages.put(source,
                targets.stream().filter(target -> !primary(target).equals(primary(source))).toList()));
        return languages;
    }

    private static String primary(String code) {
        return code.toLowerCase(Locale.ROOT).split("-", 2)[0];
    }

    @Override
    public Result translate(List<String> html, @Nullable String source, String target) throws IOException {
        var body = new LinkedHashMap<String, Object>();
        body.put("text", html);
        if (source != null) {
            body.put("source_lang", source.toUpperCase(Locale.ROOT));
        }
        body.put("target_lang", target.toUpperCase(Locale.ROOT));
        body.put("tag_handling", "html");
        var translations = http.post(base.resolve("/v2/translate"), headers, body).path("translations");
        var translated = new ArrayList<String>();
        for (var translation : translations) {
            if (!translation.path("text").isString()) {
                throw new IOException("DeepL's response has a translation with no text");
            }
            translated.add(translation.path("text").asString());
        }
        if (translated.size() != html.size()) {
            throw new IOException("DeepL gave " + translated.size() + " translations for " + html.size() + " texts");
        }
        var detected = translations.path(0).path("detected_source_language").asString("");
        return new Result(translated, detected.isEmpty() ? source : detected);
    }

    @Override
    public void close() throws IOException {
        http.close();
    }
}
