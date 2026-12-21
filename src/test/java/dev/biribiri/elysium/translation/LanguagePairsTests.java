package dev.biribiri.elysium.translation;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class LanguagePairsTests {

    private static final List<String> DEEPL_TARGETS = List.of("de", "en-GB", "en-US", "pt-PT", "pt-BR", "zh-HANS", "zh-HANT");

    private final LanguagePairs pairs = new LanguagePairs(Map.of(
            "de", DEEPL_TARGETS, "en", DEEPL_TARGETS, "pt", DEEPL_TARGETS, "zh", DEEPL_TARGETS));

    @Test
    void listsEachLanguageUnderTheCodesAppsUse() {
        assertThat(pairs.list().get("de"))
                .containsExactly("en", "en-GB", "en-US", "pt", "pt-BR", "pt-PT", "zh", "zh-CN", "zh-Hans", "zh-Hant", "zh-TW");
        assertThat(pairs.list().get("en")).contains("de", "pt").doesNotContain("en", "en-US", "en-GB");
        assertThat(pairs.list().get("und")).contains("de", "en", "zh-CN");
        assertThat(pairs.list()).containsKey("zh-CN");
    }

    @Test
    void usesTheProvidersOwnCodes() {
        assertThat(pairs.find("de", "en")).contains(new LanguagePairs.Pair("de", "en", "en-US"));
        assertThat(pairs.find("de-AT", "en-AU")).contains(new LanguagePairs.Pair("de", "en-GB", "en-GB"));
        assertThat(pairs.find("de", "pt-pt")).contains(new LanguagePairs.Pair("de", "pt-PT", "pt-PT"));
        assertThat(pairs.find(null, "zh-HK")).get().extracting(LanguagePairs.Pair::providerTarget).isEqualTo("zh-HANT");
        assertThat(pairs.find("de", "zh-SG")).get().extracting(LanguagePairs.Pair::providerTarget).isEqualTo("zh-HANS");
    }

    @Test
    void hasNothingToTranslateWithinALanguage() {
        assertThat(pairs.find("en-GB", "en-US")).isEmpty();
        assertThat(pairs.find("pt", "pt-BR")).isEmpty();
        assertThat(pairs.find("zh-CN", "zh-TW")).isPresent();
    }

    @Test
    void refusesLanguagesTheProviderLacks() {
        assertThat(pairs.find("de", "tlh")).isEmpty();
        assertThat(pairs.find("tlh", "de")).isEmpty();
        assertThat(pairs.hasSource("tlh")).isFalse();
        assertThat(pairs.hasSource("de-CH")).isTrue();
        assertThat(pairs.hasSource(null)).isTrue();
    }

    @Test
    void detectsALanguageThatIsMarkedAsUnknown() {
        assertThat(pairs.hasSource("und")).isTrue();
        assertThat(pairs.find("und", "de")).contains(new LanguagePairs.Pair(null, "de", "de"));
    }

    @Test
    void takesBothCodesForNorwegian() {
        var norwegian = new LanguagePairs(Map.of("nb", List.of("en"), "en", List.of("nb")));

        assertThat(norwegian.hasSource("no")).isTrue();
        assertThat(norwegian.find("en", "no")).contains(new LanguagePairs.Pair("en", "no", "nb"));
        assertThat(norwegian.list()).containsKeys("no", "nb");
    }

    @Test
    void leavesOutALanguageThatCantBeTranslated() {
        assertThat(new LanguagePairs(Map.of("en", List.of("en"))).hasSource("en")).isFalse();
    }

    @Test
    void findsTheClosestCode() {
        assertThat(LanguageCodes.find(List.of("pt", "pt-BR"), "pt-br")).contains("pt-BR");
        assertThat(LanguageCodes.find(List.of("fr", "pt-BR"), "pt")).contains("pt-BR");
        assertThat(LanguageCodes.find(List.of("zh-CN", "zh-TW"), "zh-Hant")).contains("zh-TW");
        assertThat(LanguageCodes.find(List.of("zh-CN"), "zh-TW")).contains("zh-CN");
        assertThat(LanguageCodes.find(List.of("fr"), "")).isEmpty();
    }
}
