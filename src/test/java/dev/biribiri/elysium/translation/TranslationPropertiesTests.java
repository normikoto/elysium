package dev.biribiri.elysium.translation;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;

class TranslationPropertiesTests {

    private final ApplicationContextRunner context = new ApplicationContextRunner().withUserConfiguration(Config.class);

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(TranslationProperties.class)
    static class Config {
    }

    @Test
    void hasNoProviderUnlessOneIsSet() {
        context.withPropertyValues("elysium.translation.deepl.api-key=", "elysium.translation.libretranslate.url= ",
                        "elysium.translation.libretranslate.api-key=")
                .run(started -> {
                    var properties = started.getBean(TranslationProperties.class);
                    assertThat(properties.deepl()).isNull();
                    assertThat(properties.libretranslate()).isNull();
                });
    }

    @Test
    void readsTheNamesInTheEnvironmentExample() {
        context.withSystemProperties("ELYSIUM_TRANSLATION_LIBRETRANSLATE_URL=http://localhost:5000")
                .run(started -> assertThat(started).hasNotFailed());
        context.withPropertyValues("elysium.translation.libretranslate.url=http://localhost:5000",
                        "elysium.translation.libretranslate.api-key=secret")
                .run(started -> {
                    var properties = started.getBean(TranslationProperties.class);
                    assertThat(properties.libretranslate())
                            .isEqualTo(new TranslationProperties.LibreTranslate("http://localhost:5000", "secret"));
                    assertThat(properties.toString()).doesNotContain("secret");
                });
    }

    @Test
    void refusesBothProviders() {
        context.withPropertyValues("elysium.translation.deepl.api-key=secret",
                        "elysium.translation.libretranslate.url=http://localhost:5000")
                .run(started -> assertThat(started).getFailure().rootCause()
                        .hasMessageContaining("not both").hasMessageNotContaining("secret"));
    }

    @Test
    void refusesAKeyWithNoServer() {
        context.withPropertyValues("elysium.translation.libretranslate.api-key=secret")
                .run(started -> assertThat(started).getFailure().rootCause()
                        .hasMessageContaining("libretranslate.url").hasMessageNotContaining("secret"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"localhost:5000", "ftp://localhost", "http://", "http://user:pass@localhost",
            "http://localhost?a=b", "http://localhost#a", "not a url"})
    void refusesABadUrl(String url) {
        context.withPropertyValues("elysium.translation.libretranslate.url=" + url)
                .run(started -> assertThat(started).getFailure().rootCause()
                        .hasMessageContaining("must be an http(s) URL").hasMessageNotContaining("pass@"));
    }
}
