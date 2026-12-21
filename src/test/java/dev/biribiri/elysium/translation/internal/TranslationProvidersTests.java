package dev.biribiri.elysium.translation.internal;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIOException;

/**
 * What's sent to each provider and read from it, over real HTTP.
 */
class TranslationProvidersTests {

    private final JsonMapper json = new JsonMapper();
    private final CountDownLatch finished = new CountDownLatch(1);
    private HttpServer server;
    private URI base;
    private DeepL deepl;
    private LibreTranslate libretranslate;

    private volatile int status = 200;
    private volatile String answer = "{}";
    private volatile boolean stalled;
    private volatile String path = "";
    private volatile String authorization = "";
    private volatile String body = "";

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", exchange -> {
            path = exchange.getRequestMethod() + " " + exchange.getRequestURI();
            authorization = String.valueOf(exchange.getRequestHeaders().getFirst("Authorization"));
            body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            if (stalled) {
                try {
                    finished.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            var bytes = answer.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Location", "/elsewhere");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        base = URI.create("http://" + server.getAddress().getAddress().getHostAddress() + ":" + server.getAddress().getPort());
        var http = new ProviderHttpClient(json, "Elysium/test", Duration.ofSeconds(1));
        deepl = new DeepL(http, "secret", base);
        libretranslate = new LibreTranslate(http, base + "/translator", "secret");
    }

    @AfterEach
    void tearDown() throws IOException {
        finished.countDown();
        deepl.close();
        server.stop(0);
    }

    @Test
    void translatesWithDeepL() throws IOException {
        answer = """
                {"translations": [{"detected_source_language": "EN", "text": "<p>Salut</p>"},
                                  {"detected_source_language": "EN", "text": "Oui"}]}""";

        assertThat(deepl.translate(List.of("<p>Hé</p>", "Yes"), "en", "pt-BR"))
                .isEqualTo(new TranslationProvider.Result(List.of("<p>Salut</p>", "Oui"), "EN"));
        assertThat(path).isEqualTo("POST /v2/translate");
        assertThat(authorization).isEqualTo("DeepL-Auth-Key secret");
        assertThat(json.readTree(body)).isEqualTo(json.readTree("""
                {"text": ["<p>Hé</p>", "Yes"], "source_lang": "EN", "target_lang": "PT-BR", "tag_handling": "html"}"""));

        deepl.translate(List.of("Hi", "Yes"), null, "fr");
        assertThat(json.readTree(body).has("source_lang")).isFalse();
    }

    @Test
    void listsDeepLsLanguages() throws IOException {
        answer = """
                [{"lang": "en", "name": "English", "usable_as_source": true, "usable_as_target": false},
                 {"lang": "en-US", "name": "English (American)", "usable_as_source": false, "usable_as_target": true},
                 {"lang": "zh", "name": "Chinese", "usable_as_source": true, "usable_as_target": true},
                 {"lang": "zh-Hant", "name": "Chinese (traditional)", "usable_as_source": false, "usable_as_target": true}]""";

        assertThat(deepl.languages())
                .isEqualTo(Map.of("en", List.of("zh", "zh-Hant"), "zh", List.of("en-US")));
        assertThat(path).isEqualTo("GET /v3/languages?resource=translate_text");
        assertThat(authorization).isEqualTo("DeepL-Auth-Key secret");
    }

    @Test
    void choosesDeepLsHostByTheKey() {
        assertThat(DeepL.host("abc:fx")).isEqualTo(URI.create("https://api-free.deepl.com"));
        assertThat(DeepL.host("abc")).isEqualTo(URI.create("https://api.deepl.com"));
    }

    @Test
    void translatesWithLibreTranslate() throws IOException {
        answer = """
                {"translatedText": ["<p>Salut</p>", "Oui"],
                 "detectedLanguage": [{"confidence": 90, "language": "en"}, {"confidence": 90, "language": "en"}]}""";

        assertThat(libretranslate.translate(List.of("<p>Hi</p>", "Yes"), null, "fr"))
                .isEqualTo(new TranslationProvider.Result(List.of("<p>Salut</p>", "Oui"), "en"));
        assertThat(path).isEqualTo("POST /translator/translate");
        assertThat(json.readTree(body)).isEqualTo(json.readTree("""
                {"q": ["<p>Hi</p>", "Yes"], "source": "auto", "target": "fr", "format": "html", "api_key": "secret"}"""));

        answer = "{\"translatedText\": [\"Salut\"]}";
        assertThat(libretranslate.translate(List.of("Hi"), "en", "fr").sourceLanguage()).isEqualTo("en");
    }

    @Test
    void listsLibreTranslatesLanguages() throws IOException {
        answer = """
                [{"code": "en", "name": "English", "targets": ["en", "fr"]},
                 {"code": "fr", "name": "French", "targets": ["en"]}]""";

        assertThat(libretranslate.languages()).isEqualTo(Map.of("en", List.of("en", "fr"), "fr", List.of("en")));
        assertThat(path).isEqualTo("GET /translator/languages");
    }

    /**
     * 307 would repeat the request, key and all, somewhere else.
     */
    @ParameterizedTest
    @ValueSource(ints = {307, 400, 403, 429, 456, 500})
    void failsOnAnyOtherStatus(int refusal) {
        status = refusal;
        answer = "{\"error\": \"Hello\"}";

        assertThatIOException().isThrownBy(() -> deepl.translate(List.of("Hello"), "en", "fr"))
                .withMessage("The translation provider answered " + refusal);
        assertThatIOException().isThrownBy(() -> libretranslate.translate(List.of("Hello"), "en", "fr"));
        assertThat(path).isEqualTo("POST /translator/translate");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "<html>", "{}", "[]", "null", "{\"translatedText\": \"Salut\", \"translations\": 1}",
            "{\"translatedText\": [\"Salut\"], \"translations\": [{\"text\": \"Salut\"}]}",
            "{\"translatedText\": [\"Salut\", {}], \"translations\": [{\"text\": \"Salut\"}, {\"text\": {}}]}"})
    void failsOnAnAnswerThatIsntATranslationOfEachText(String broken) {
        answer = broken;

        assertThatIOException().isThrownBy(() -> deepl.translate(List.of("Hello", "Yes"), "en", "fr"));
        assertThatIOException().isThrownBy(() -> libretranslate.translate(List.of("Hello", "Yes"), "en", "fr"));
        assertThatIOException().isThrownBy(deepl::languages);
        assertThatIOException().isThrownBy(libretranslate::languages);
    }

    @Test
    void givesUpOnASlowProvider() {
        stalled = true;

        assertThatIOException().isThrownBy(() -> deepl.translate(List.of("Hello"), "en", "fr"));
    }
}
