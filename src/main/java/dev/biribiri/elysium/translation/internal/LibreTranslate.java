package dev.biribiri.elysium.translation.internal;

import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * A LibreTranslate server, which can be the admin's own.
 */
public class LibreTranslate implements TranslationProvider {

    private final ProviderHttpClient http;
    private final URI base;
    private final @Nullable String apiKey;

    /**
     * @param url can have a path, for a server behind a proxy
     */
    public LibreTranslate(ProviderHttpClient http, String url, @Nullable String apiKey) {
        this.http = http;
        this.base = URI.create(url.endsWith("/") ? url : url + "/");
        this.apiKey = apiKey;
    }

    @Override
    public String name() {
        return "LibreTranslate";
    }

    @Override
    public Map<String, List<String>> languages() throws IOException {
        var languages = new LinkedHashMap<String, List<String>>();
        for (var language : http.get(base.resolve("languages"), Map.of())) {
            var code = language.path("code").asString("");
            var targets = new ArrayList<String>();
            language.path("targets").forEach(target -> targets.add(target.asString("")));
            targets.removeIf(String::isEmpty);
            if (!code.isEmpty() && !targets.isEmpty()) {
                languages.put(code, targets);
            }
        }
        if (languages.isEmpty()) {
            throw new IOException("LibreTranslate listed no languages");
        }
        return languages;
    }

    @Override
    public Result translate(List<String> html, @Nullable String source, String target) throws IOException {
        var body = new LinkedHashMap<String, Object>();
        body.put("q", html);
        body.put("source", Objects.requireNonNullElse(source, "auto"));
        body.put("target", target);
        body.put("format", "html");
        if (apiKey != null) {
            body.put("api_key", apiKey);
        }
        var response = http.post(base.resolve("translate"), Map.of(), body);
        var translated = new ArrayList<String>();
        for (var text : response.path("translatedText")) {
            if (!text.isString()) {
                throw new IOException("LibreTranslate's response has a translation that isn't text");
            }
            translated.add(text.asString());
        }
        if (translated.size() != html.size()) {
            throw new IOException(
                    "LibreTranslate gave " + translated.size() + " translations for " + html.size() + " texts");
        }
        var detected = response.path("detectedLanguage").path(0).path("language").asString("");
        return new Result(translated, detected.isEmpty() ? source : detected);
    }

    @Override
    public void close() throws IOException {
        http.close();
    }
}
