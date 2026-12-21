package dev.biribiri.elysium;

import com.jayway.jsonpath.JsonPath;
import com.sun.net.httpserver.HttpServer;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.actor.RemoteActorProfile;
import dev.biribiri.elysium.content.RemoteStatus;
import dev.biribiri.elysium.content.RemoteStatuses;
import dev.biribiri.elysium.content.Visibility;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasItems;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Translating statuses through a LibreTranslate server, which here only puts the language in front of each text.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = {
        "elysium.instance.base-url=https://elysium.example",
        "elysium.instance.languages=de",
        "elysium.rate-limit.enabled=true",
        "elysium.jobs.worker-enabled=false"
})
@AutoConfigureMockMvc
class TranslationIntegrationTests {

    private static final String PASSWORD = "correct horse battery staple";
    private static final JsonMapper JSON = new JsonMapper();
    private static final Map<String, String> TOKENS = new HashMap<>();
    private static final List<JsonNode> REQUESTS = new CopyOnWriteArrayList<>();
    private static final HttpServer SERVER = startServer();
    private static volatile boolean failing;

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcClient jdbc;
    @Autowired
    private ActorService actors;
    @Autowired
    private RemoteStatuses remoteStatuses;

    private static HttpServer startServer() {
        try {
            var server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.createContext("/", exchange -> {
                Object answer;
                if (exchange.getRequestURI().getPath().equals("/languages")) {
                    var all = List.of("de", "en", "fr", "pt-BR");
                    answer = all.stream().map(code -> Map.of("code", code, "targets", all)).toList();
                } else {
                    var request = JSON.readTree(exchange.getRequestBody().readAllBytes());
                    REQUESTS.add(request);
                    var target = request.get("target").asString();
                    var source = request.get("source").asString();
                    var texts = request.get("q").valueStream()
                            .map(text -> text.asString().startsWith("<p>")
                                    ? text.asString().replace("<p>", "<p>[" + target + "] ")
                                    : "[" + target + "] " + text.asString())
                            .toList();
                    answer = Map.of("translatedText", texts, "detectedLanguage",
                            texts.stream().map(text -> Map.of("language", source.equals("auto") ? "en" : source)).toList());
                }
                var body = JSON.writeValueAsBytes(answer);
                exchange.sendResponseHeaders(failing ? 500 : 200, body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void provider(DynamicPropertyRegistry registry) {
        registry.add("elysium.translation.libretranslate.url", () -> "http://"
                + SERVER.getAddress().getAddress().getHostAddress() + ":" + SERVER.getAddress().getPort());
    }

    @AfterAll
    static void stopServer() {
        SERVER.stop(0);
    }

    @BeforeEach
    void setUp() throws Exception {
        failing = false;
        TestAccounts.makeSureAnAccountExists(actors);
        // This waits for the provider, so that translatable doesn't depend on when the languages arrive.
        mockMvc.perform(get("/api/v1/instance/translation_languages")).andExpect(status().isOk());
        REQUESTS.clear();
    }

    @Test
    void listsTheLanguagesWithoutAToken() throws Exception {
        mockMvc.perform(get("/api/v1/instance/translation_languages"))
                .andExpect(jsonPath("$.en", contains("de", "fr", "pt", "pt-BR")))
                .andExpect(jsonPath("$.und", hasItems("de", "en", "fr")));
    }

    @Test
    void translatesEverythingInAStatus() throws Exception {
        var id = create("""
                {"status": "Hello :blobcat: <script>", "language": "en", "spoiler_text": "Careful",
                 "poll": {"options": ["Yes", "No"], "expires_in": 3600}}""");

        mockMvc.perform(get("/api/v1/statuses/" + id))
                .andExpect(jsonPath("$.translatable").value(true))
                .andExpect(jsonPath("$.translation_languages", empty()));
        mockMvc.perform(translate(id).contentType(MediaType.APPLICATION_JSON).content("{\"lang\": \"fr\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").value("<p>[fr] Hello :blobcat: &lt;script&gt;</p>"))
                .andExpect(jsonPath("$.spoiler_text").value("[fr] Careful"))
                .andExpect(jsonPath("$.poll.id").value(id))
                .andExpect(jsonPath("$.poll.options[*].title", contains("[fr] Yes", "[fr] No")))
                .andExpect(jsonPath("$.media_attachments", empty()))
                .andExpect(jsonPath("$.detected_source_language").value("en"))
                .andExpect(jsonPath("$.language").value("fr"))
                .andExpect(jsonPath("$.provider").value("LibreTranslate"));
        mockMvc.perform(translate(id).param("lang", "fr")).andExpect(status().isOk());
        assertThat(REQUESTS).singleElement().satisfies(request ->
                assertThat(request.get("q").get(0).asString()).contains("<span translate=\"no\">:blobcat:</span>"));
    }

    @Test
    void translatesAttachmentDescriptions() throws Exception {
        var media = new String[2];
        for (var i = 0; i < media.length; i++) {
            var upload = multipart("/api/v2/media")
                    .file(new MockMultipartFile("file", "a.png", "image/png", TestImages.png(4 + i, 4)));
            if (i == 1) {
                upload.param("description", "A cat");
            }
            media[i] = JsonPath.read(mockMvc.perform(upload.header("Authorization", "Bearer " + token("alice")))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.id");
        }
        var id = create("{\"language\": \"en\", \"media_ids\": [\"" + media[0] + "\", \"" + media[1] + "\"]}");

        mockMvc.perform(translate(id).param("lang", "fr"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.media_attachments[*].id", contains(media[0], media[1])))
                .andExpect(jsonPath("$.media_attachments[*].description", contains("", "[fr] A cat")));
    }

    @Test
    void translatesWhatABoostBoosts() throws Exception {
        var id = create("{\"status\": \"Boost me\", \"language\": \"en\"}");
        var boost = JsonPath.<String>read(mockMvc.perform(withToken(post("/api/v1/statuses/" + id + "/reblog"), "bob"))
                .andExpect(jsonPath("$.translatable").value(false))
                .andExpect(jsonPath("$.reblog.translatable").value(true))
                .andReturn().getResponse().getContentAsString(), "$.id");

        mockMvc.perform(translate(boost).param("lang", "fr"))
                .andExpect(jsonPath("$.content").value("<p>[fr] Boost me</p>"));
    }

    @Test
    void detectsTheLanguageOfARemoteStatusThatGaveNone() throws Exception {
        var host = "remote" + UUID.randomUUID() + ".example";
        var uri = URI.create("https://" + host + "/users/carl");
        var author = actors.upsertRemote(new RemoteActorProfile(
                uri, "carl", host, URI.create(uri + "/inbox"), null, null, null, null)).id();
        var id = remoteStatuses.storeRemote(new RemoteStatus(URI.create(uri + "/notes/1"), null, author, "<p>Hi there</p>",
                null, null, Visibility.UNLISTED, false, null, Instant.now())).orElseThrow().toString();

        mockMvc.perform(get("/api/v1/statuses/" + id)).andExpect(jsonPath("$.translatable").value(true));
        mockMvc.perform(translate(id).param("lang", "fr"))
                .andExpect(jsonPath("$.content").value("<p>[fr] Hi there</p>"))
                .andExpect(jsonPath("$.detected_source_language").value("en"));
        assertThat(REQUESTS).singleElement()
                .satisfies(request -> assertThat(request.get("source").asString()).isEqualTo("auto"));
    }

    @Test
    void prefersTheAuthorsOwnTranslation() throws Exception {
        var id = create("""
                {"status": "Good morning", "language": "en", "translations": {"fr": {"status": "Bonjour"}}}""");

        mockMvc.perform(translate(id).param("lang", "fr"))
                .andExpect(jsonPath("$.content").value("<p>Bonjour</p>"))
                .andExpect(jsonPath("$.provider").value("elysium.example"));
        mockMvc.perform(translate(id)).andExpect(jsonPath("$.language").value("fr"));
        mockMvc.perform(translate(id).header("Accept-Language", "ja, fr;q=0.8, pt;q=0.5"))
                .andExpect(jsonPath("$.content").value("<p>Bonjour</p>"));
        assertThat(REQUESTS).isEmpty();

        mockMvc.perform(translate(id).header("Accept-Language", "ja, pt-PT;q=0.8, fr;q=0.5"))
                .andExpect(jsonPath("$.content").value("<p>[pt-BR] Good morning</p>"));
    }

    @Test
    void usesTheServersLanguageWhenNoneIsAskedFor() throws Exception {
        var id = create("{\"status\": \"Anything\", \"language\": \"en\"}");
        mockMvc.perform(translate(id)).andExpect(jsonPath("$.content").value("<p>[de] Anything</p>"));

        var german = create("{\"status\": \"Irgendwas\", \"language\": \"de\"}");
        mockMvc.perform(translate(german)).andExpect(status().isUnprocessableContent());
    }

    @Test
    void neverSendsWhatIsntPublic() throws Exception {
        for (var body : List.of(
                "{\"status\": \"Secret\", \"language\": \"en\", \"visibility\": \"private\"}",
                "{\"status\": \"Secret\", \"language\": \"en\", \"visibility\": \"direct\"}",
                "{\"status\": \"Secret\", \"language\": \"en\", \"local_only\": true}")) {
            var id = create(body);
            mockMvc.perform(withToken(get("/api/v1/statuses/" + id), "alice"))
                    .andExpect(jsonPath("$.translatable").value(false));
            mockMvc.perform(withToken(post("/api/v1/statuses/" + id + "/translate"), "alice").param("lang", "fr"))
                    .andExpect(status().isForbidden());
        }

        // The author's own translation still works, but no other language does.
        var id = create("""
                {"status": "Secret", "language": "en", "visibility": "private",
                 "translations": {"fr": {"status": "Secret aussi"}}}""");
        var path = "/api/v1/statuses/" + id + "/translate";
        mockMvc.perform(withToken(post(path), "alice").param("lang", "fr"))
                .andExpect(jsonPath("$.content").value("<p>Secret aussi</p>"));
        mockMvc.perform(withToken(post(path), "alice").param("lang", "de")).andExpect(status().isUnprocessableContent());
        mockMvc.perform(withToken(post(path), "alice").header("Accept-Language", "de"))
                .andExpect(jsonPath("$.language").value("fr"));
        assertThat(REQUESTS).isEmpty();
    }

    @Test
    void refusesALanguageThatIsntSupported() throws Exception {
        var id = create("{\"status\": \"Hello\", \"language\": \"en\"}");
        mockMvc.perform(translate(id).param("lang", "ja")).andExpect(status().isUnprocessableContent());
        mockMvc.perform(translate(id).param("lang", "en")).andExpect(status().isUnprocessableContent());

        var japanese = create("{\"status\": \"Konnichiwa\", \"language\": \"ja\"}");
        mockMvc.perform(get("/api/v1/statuses/" + japanese)).andExpect(jsonPath("$.translatable").value(false));
        mockMvc.perform(translate(japanese).param("lang", "en")).andExpect(status().isUnprocessableContent());
    }

    @Test
    void saysWhenTheProviderFails() throws Exception {
        var id = create("{\"status\": \"Unlucky\", \"language\": \"en\"}");
        failing = true;
        mockMvc.perform(translate(id).param("lang", "fr"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error").value("The translation service isn't available"));

        failing = false;
        mockMvc.perform(translate(id).param("lang", "fr")).andExpect(status().isOk());
    }

    @Test
    void fallsBackToTheAuthorsTranslationWhenTheProviderFails() throws Exception {
        var id = create("""
                {"status": "Good evening", "language": "en", "translations": {"fr": {"status": "Bonsoir"}}}""");
        failing = true;

        mockMvc.perform(translate(id).header("Accept-Language", "de, fr;q=0.5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").value("<p>Bonsoir</p>"));
        mockMvc.perform(translate(id).param("lang", "de")).andExpect(status().isServiceUnavailable());
    }

    @Test
    void limitsEachAccount() throws Exception {
        var id = create("{\"status\": \"Once\", \"language\": \"en\"}");
        mockMvc.perform(withToken(post("/api/v1/statuses/" + id + "/translate"), "dora").param("lang", "fr"))
                .andExpect(status().isOk());
        for (var i = 1; i < 60; i++) {
            var other = create("{\"status\": \"Number " + i + "\", \"language\": \"en\"}");
            mockMvc.perform(withToken(post("/api/v1/statuses/" + other + "/translate"), "dora").param("lang", "fr"))
                    .andExpect(status().isOk());
        }

        mockMvc.perform(withToken(post("/api/v1/statuses/" + id + "/translate"), "dora").param("lang", "de"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"));
        mockMvc.perform(withToken(post("/api/v1/statuses/" + id + "/translate"), "dora").param("lang", "fr"))
                .andExpect(status().isOk());
    }

    private MockHttpServletRequestBuilder translate(String id) throws Exception {
        return withToken(post("/api/v1/statuses/" + id + "/translate"), "bob");
    }

    private String create(String body) throws Exception {
        var created = mockMvc.perform(withToken(post("/api/v1/statuses"), "alice")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(created, "$.id");
    }

    private MockHttpServletRequestBuilder withToken(MockHttpServletRequestBuilder request, String username) throws Exception {
        return request.header("Authorization", "Bearer " + token(username));
    }

    private String token(String username) throws Exception {
        var cached = TOKENS.get(username);
        if (cached != null) {
            return cached;
        }
        mockMvc.perform(post("/signup").with(csrf())
                        .param("invite", TestAccounts.invite(jdbc))
                        .param("username", username)
                        .param("password", PASSWORD)
                        .param("confirmPassword", PASSWORD))
                .andExpect(status().is3xxRedirection());
        var token = TestOAuth.userToken(mockMvc, username, PASSWORD, "read write");
        TOKENS.put(username, token);
        return token;
    }
}
