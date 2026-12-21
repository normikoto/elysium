package dev.biribiri.elysium.translation;

import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;

/**
 * Which provider translates posts. Nothing is machine translated unless one is set, and only one can be, so that text
 * never goes to a service the admin didn't mean to use.
 */
@ConfigurationProperties("elysium.translation")
public record TranslationProperties(@Nullable DeepL deepl, @Nullable LibreTranslate libretranslate) {

    public TranslationProperties {
        deepl = deepl == null || deepl.apiKey() == null ? null : deepl;
        if (libretranslate != null && libretranslate.url() == null) {
            if (libretranslate.apiKey() != null) {
                throw new IllegalArgumentException(
                        "elysium.translation.libretranslate.api-key needs elysium.translation.libretranslate.url");
            }
            libretranslate = null;
        }
        if (deepl != null && libretranslate != null) {
            throw new IllegalArgumentException("Set either elysium.translation.deepl.api-key or "
                    + "elysium.translation.libretranslate.url, not both");
        }
    }

    /**
     * @param apiKey null if it's not used. A blank one counts as unset, as a line left empty in {@code .env} is
     */
    public record DeepL(@Nullable String apiKey) {

        public DeepL {
            apiKey = blankToNull(apiKey);
        }

        /**
         * Keeps the key out of logs and error messages.
         */
        @Override
        public String toString() {
            return "DeepL[apiKey=" + (apiKey == null ? "unset" : "set") + "]";
        }
    }

    /**
     * @param url    the server's address, which can have a path, or null if it's not used
     * @param apiKey null for a server that doesn't ask for one
     */
    public record LibreTranslate(@Nullable String url, @Nullable String apiKey) {

        public LibreTranslate {
            url = blankToNull(url);
            apiKey = blankToNull(apiKey);
            if (url != null && !isUsable(url)) {
                // The value isn't included because it may contain credentials.
                throw new IllegalArgumentException("elysium.translation.libretranslate.url must be an http(s) URL "
                        + "with no credentials, query, or fragment");
            }
        }

        /**
         * Keeps the key out of logs and error messages.
         */
        @Override
        public String toString() {
            return "LibreTranslate[url=" + url + ", apiKey=" + (apiKey == null ? "unset" : "set") + "]";
        }

        private static boolean isUsable(String url) {
            try {
                var parsed = new URI(url);
                var scheme = parsed.getScheme() == null ? "" : parsed.getScheme().toLowerCase(Locale.ROOT);
                return (scheme.equals("http") || scheme.equals("https")) && parsed.getHost() != null
                        && parsed.getRawUserInfo() == null && parsed.getRawQuery() == null
                        && parsed.getRawFragment() == null;
            } catch (URISyntaxException e) {
                return false;
            }
        }
    }

    private static @Nullable String blankToNull(@Nullable String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
