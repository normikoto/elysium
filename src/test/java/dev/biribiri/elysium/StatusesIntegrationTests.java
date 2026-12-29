package dev.biribiri.elysium;

import com.jayway.jsonpath.JsonPath;
import org.hamcrest.Matcher;
import dev.biribiri.elysium.content.CustomEmojis;
import dev.biribiri.elysium.content.StatusPublished;
import dev.biribiri.elysium.content.StatusStored;
import dev.biribiri.elysium.actor.Actor;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.actor.IdPage;
import dev.biribiri.elysium.actor.RemoteActorProfile;
import dev.biribiri.elysium.content.RemoteEdit;
import dev.biribiri.elysium.content.RemoteStatus;
import dev.biribiri.elysium.content.RemoteStatuses;
import dev.biribiri.elysium.content.StatusDeleted;
import dev.biribiri.elysium.content.StatusEdited;
import dev.biribiri.elysium.content.StatusNoteChanged;
import dev.biribiri.elysium.content.StatusService;
import dev.biribiri.elysium.content.StatusThreadsMerged;
import dev.biribiri.elysium.content.Visibility;
import dev.biribiri.elysium.timeline.internal.TimelineRepository;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockPart;
import org.springframework.test.context.bean.override.mockito.MockReset;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = {
        "elysium.instance.base-url=https://elysium.example"
})
@AutoConfigureMockMvc
@RecordApplicationEvents
class StatusesIntegrationTests {

    private static final String PASSWORD = "correct horse battery staple";
    private static final String TIMELINE = "/api/v1/timelines/public";
    private static final String HOME = "/api/v1/timelines/home";
    private static final String DIRECT = "/api/v1/timelines/direct";
    private static final String VERIFY_CREDENTIALS = "/api/v1/accounts/verify_credentials";

    /**
     * Logging in is slow because of Argon2, so each token is only created once. Spring reuses the context, and with it
     * the database, for every test in this class.
     */
    private static final Map<String, String> TOKENS = new HashMap<>();

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private ApplicationEvents events;

    /**
     * Never reset, so that the stub {@link HiddenAuthors} installs stays.
     */
    @MockitoSpyBean(reset = MockReset.NONE)
    private ActorService actors;

    @Autowired
    private StatusService statuses;
    @Autowired
    private CustomEmojis emojis;
    @Autowired
    private RemoteStatuses remoteStatuses;
    @Autowired
    private TimelineRepository timelines;

    @BeforeEach
    void setUp() {
        jdbc.sql("DELETE FROM status").update();
        jdbc.sql("DELETE FROM follow").update();
        jdbc.sql("DELETE FROM domain_block").update();
        jdbc.sql("UPDATE actor SET limited_at = NULL").update();
        TestAccounts.makeSureAnAccountExists(actors);
    }

    // Creating

    @Test
    void createsFromAForm() throws Exception {
        mockMvc.perform(withToken(post("/api/v1/statuses"), alice())
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("status", "Hello <b>world</b>")
                        .param("spoiler_text", "Greeting")
                        .param("language", "en")
                        .param("visibility", "unlisted"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").isString())
                .andExpect(jsonPath("$.created_at").value(containsString(".")))
                .andExpect(jsonPath("$.content").value("<p>Hello &lt;b&gt;world&lt;/b&gt;</p>"))
                .andExpect(jsonPath("$.spoiler_text").value("Greeting"))
                .andExpect(jsonPath("$.pleroma.local").value(true))
                .andExpect(jsonPath("$.pleroma.parent_visible").value(false))
                .andExpect(jsonPath("$.pleroma.content['text/plain']").value("Hello <b>world</b>"))
                .andExpect(jsonPath("$.pleroma.spoiler_text['text/plain']").value("Greeting"))
                .andExpect(jsonPath("$.sensitive").value(true))
                .andExpect(jsonPath("$.language").value("en"))
                .andExpect(jsonPath("$.visibility").value("unlisted"))
                .andExpect(jsonPath("$.uri").value(containsString("https://elysium.example/users/alice/statuses/")))
                .andExpect(jsonPath("$.url").value(containsString("https://elysium.example/users/alice/statuses/")))
                .andExpect(jsonPath("$.text").doesNotExist())
                .andExpect(jsonPath("$.account.username").value("alice"))
                .andExpect(jsonPath("$.account.statuses_count").value(1))
                .andExpect(jsonPath("$.media_attachments", empty()))
                .andExpect(jsonPath("$.favourited").value(false));
    }

    @Test
    void createsFromJson() throws Exception {
        mockMvc.perform(withToken(post("/api/v1/statuses"), alice())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"status": "Hello", "sensitive": true, "visibility": "private", "poll": null,
                                 "media_ids": [], "scheduled_at": null, "in_reply_to_id": null}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").value("<p>Hello</p>"))
                .andExpect(jsonPath("$.sensitive").value(true))
                .andExpect(jsonPath("$.visibility").value("private"));
    }

    @Test
    void createsFromMultipart() throws Exception {
        mockMvc.perform(multipart("/api/v1/statuses")
                        .part(new MockPart("status", "Hello".getBytes(StandardCharsets.UTF_8)))
                        .part(new MockPart("sensitive", "false".getBytes(StandardCharsets.UTF_8)))
                        .header("Authorization", "Bearer " + alice()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").value("<p>Hello</p>"))
                .andExpect(jsonPath("$.sensitive").value(false))
                .andExpect(jsonPath("$.visibility").value("public"));
    }

    @Test
    void treatsEmptyFormFieldsAndNullJsonValuesAsMissing() throws Exception {
        mockMvc.perform(withToken(post("/api/v1/statuses"), alice())
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("status", "Hello")
                        .param("in_reply_to_id", "")
                        .param("language", "")
                        .param("scheduled_at", ""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.visibility").value("public"))
                .andExpect(jsonPath("$.language").value(nullValue()));
        mockMvc.perform(jsonCreateRequest(alice(), """
                        {"status": "Hello", "visibility": null, "sensitive": null, "spoiler_text": null,
                         "language": "", "in_reply_to_id": null}
                        """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.visibility").value("public"));
    }

    @Test
    void rejectsAFormVisibilityThatIsEmptyOrAmbiguous() throws Exception {
        for (var request : List.of(
                createRequest(alice(), "Secret").param("visibility", ""),
                createRequest(alice(), "Secret").param("visibility", "", "direct"),
                createRequest(alice(), "Secret").param("visibility", "public", "direct"),
                createRequest(alice(), "Secret").param("visibility[]", "private"),
                createRequest(alice(), "Secret").param("visibility[]", ""))) {
            mockMvc.perform(request)
                    .andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.error").value(containsString("Validation failed")));
        }
        assertThat(jdbc.sql("SELECT count(*) FROM status").query(Long.class).single()).isZero();
    }

    /**
     * Its own account, since its default isn't reset between tests.
     */
    @Test
    void aMissingVisibilityIsTheAccountsDefault() throws Exception {
        var token = token("dana", "read write");
        mockMvc.perform(withToken(patch("/api/v1/accounts/update_credentials"), token)
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("source[privacy]", "private"))
                .andExpect(status().isOk());

        mockMvc.perform(createRequest(token, "Form"))
                .andExpect(jsonPath("$.visibility").value("private"));
        mockMvc.perform(jsonCreateRequest(token, "{\"status\": \"JSON\", \"visibility\": null}"))
                .andExpect(jsonPath("$.visibility").value("private"));
        mockMvc.perform(createRequest(token, "Chosen").param("visibility", "public"))
                .andExpect(jsonPath("$.visibility").value("public"));
        mockMvc.perform(createRequest(token, "Later").param("scheduled_at", "2099-06-01T09:00:00Z"))
                .andExpect(jsonPath("$.params.visibility").value("private"));

        var original = create(alice(), "Boost me");
        mockMvc.perform(withToken(post("/api/v1/statuses/" + original + "/reblog"), token))
                .andExpect(jsonPath("$.visibility").value("private"));
        var other = create(alice(), "Boost me publicly");
        mockMvc.perform(withToken(post("/api/v1/statuses/" + other + "/reblog"), token)
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("visibility", "public"))
                .andExpect(jsonPath("$.visibility").value("public"));
    }

    /**
     * Its own account, since its default isn't reset between tests.
     */
    @Test
    void aMissingOrEmptyLanguageIsTheAccountsDefault() throws Exception {
        var token = token("lena", "read write");
        mockMvc.perform(createRequest(token, "None yet"))
                .andExpect(jsonPath("$.language").value(nullValue()));
        mockMvc.perform(withToken(patch("/api/v1/accounts/update_credentials"), token)
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("source[language]", "fr"))
                .andExpect(status().isOk());

        mockMvc.perform(createRequest(token, "Form"))
                .andExpect(jsonPath("$.language").value("fr"));
        mockMvc.perform(createRequest(token, "Empty").param("language", ""))
                .andExpect(jsonPath("$.language").value("fr"));
        mockMvc.perform(jsonCreateRequest(token, "{\"status\": \"JSON\", \"language\": null}"))
                .andExpect(jsonPath("$.language").value("fr"));
        mockMvc.perform(createRequest(token, "Chosen").param("language", "de"))
                .andExpect(jsonPath("$.language").value("de"));
        mockMvc.perform(createRequest(token, "Later").param("scheduled_at", "2099-06-01T09:00:00Z"))
                .andExpect(jsonPath("$.params.language").value("fr"));

        // An edit keeps the status's own language, rather than taking the default.
        var id = expectCreated(createRequest(token, "Hallo").param("language", "de"));
        mockMvc.perform(withToken(put("/api/v1/statuses/" + id), token)
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("status", "Hallo again"))
                .andExpect(jsonPath("$.language").value("de"));
    }

    @Test
    void idsFollowTheOrderStatusesAreCommittedIn() throws Exception {
        var token = alice();
        try (var executor = Executors.newFixedThreadPool(16)) {
            List<Callable<String>> creates = IntStream.range(0, 200)
                    .<Callable<String>>mapToObj(i -> () -> create(token, "Status " + i))
                    .toList();
            for (var created : executor.invokeAll(creates)) {
                created.get();
            }
        }
        // Inside the lock, a transaction gets its ID at its first write, so these numbers follow the commit order.
        var byCommit = jdbc.sql("SELECT id FROM status ORDER BY xmin::text::bigint").query(String.class).list();
        var byId = jdbc.sql("SELECT id FROM status ORDER BY id").query(String.class).list();
        assertThat(byCommit).hasSize(200).isEqualTo(byId);
    }

    @Test
    void enforcesTheDefaultLengthLimit() throws Exception {
        expectCreated(createRequest(alice(), "a".repeat(5000)));
        mockMvc.perform(createRequest(alice(), "a".repeat(5001)))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error").value("Validation failed: Text can't be longer than 5000 characters"));
    }

    @Test
    void countsEachUrlAs23CharactersTowardTheLimit() throws Exception {
        var url = "https://a.example/" + "x".repeat(100);
        expectCreated(createRequest(alice(), url + " " + "a".repeat(5000 - 23 - 1)));
        mockMvc.perform(createRequest(alice(), url + " " + "a".repeat(5000 - 23)))
                .andExpect(status().isUnprocessableContent());
    }

    @ParameterizedTest
    @MethodSource("invalidJsonStatuses")
    void rejectsJsonThatIsNotAValidStatus(String body, String error) throws Exception {
        mockMvc.perform(jsonCreateRequest(alice(), body))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error").value(containsString(error)));
        assertThat(jdbc.sql("SELECT count(*) FROM status").query(Long.class).single()).isZero();
    }

    /**
     * Text the service refuses is covered by {@code StatusServiceTests}, so these are what depends on reading JSON. A
     * value of the wrong type is refused rather than ignored, since ignoring a visibility would post it publicly.
     */
    static Stream<Arguments> invalidJsonStatuses() {
        return Stream.of(
                arguments("{\"status\": \"\"}", "Validation failed"),
                arguments("{\"status\": \"a\\ud800b\"}", "Validation failed"),
                arguments("{\"status\": 5}", "Validation failed"),
                arguments("{\"status\": \"Hello\", \"visibility\": \"everyone\"}", "Validation failed"),
                arguments("{\"status\": \"Hello\", \"visibility\": \"\"}", "Validation failed"),
                arguments("{\"status\": \"Hello\", \"visibility\": 1}", "Validation failed"),
                arguments("{\"status\": \"Hello\", \"visibility\": {\"value\": \"direct\"}}", "Validation failed"),
                arguments("{\"status\": \"Hello\", \"visibility\": [\"direct\"]}", "Validation failed"),
                arguments("{\"status\": \"Hello\", \"in_reply_to_id\": 123}", "Validation failed"),
                arguments("{\"status\": \"Hello\", \"sensitive\": 1}", "Validation failed"),
                arguments("{\"status\": \"Hello\", \"spoiler_text\": []}", "Validation failed"),
                arguments("{\"status\": \"Hello\", \"language\": true}", "Validation failed"),
                arguments("{\"status\": \"Hello\", \"content_type\": 1}", "Validation failed"),
                arguments("{\"status\": \"Hello\", \"scheduled_at\": true}", "Validation failed"),
                arguments("", "JSON object"),
                arguments("null", "JSON object"),
                arguments("[]", "JSON object"),
                arguments("\"Hello\"", "JSON object"),
                arguments("{\"status\": ", "JSON object"));
    }

    @Test
    void limitsTheSizeOfJsonBodies() throws Exception {
        var longestEscaped = "\\ud83d\\ude00".repeat(5000);
        expectCreated(jsonCreateRequest(alice(), "{\"status\": \"" + longestEscaped + "\"}"));

        // Room is left for the status in each of its other languages.
        var tooLarge = "{\"status\": \"" + "a".repeat(2 * 1024 * 1024) + "\"}";
        mockMvc.perform(jsonCreateRequest(alice(), tooLarge))
                .andExpect(status().isContentTooLarge())
                .andExpect(jsonPath("$.error").value("Request body is too large"));
    }

    @Test
    void checksTheScopeBeforeReadingAJsonBody() throws Exception {
        var readOnly = token("alice", "read");
        for (var body : List.of("{\"status\": ", "a".repeat(1024 * 1024))) {
            mockMvc.perform(jsonCreateRequest(readOnly, body)).andExpect(status().isForbidden());
        }
    }

    @Test
    void limitsHowMuchTextUrlsCanAddToAStatus() throws Exception {
        var url = "https://a.example/" + "&".repeat(2000);
        mockMvc.perform(createRequest(alice(), (url + " ").repeat(208)))
                .andExpect(status().isUnprocessableContent());
    }

    @Test
    void createsALocalOnlyStatusThatRepliesAndQuotesKeepLocalAndEditsDoNotChange() throws Exception {
        var localOnly = expectCreated(createRequest(alice(), "Only here").param("local_only", "true"));
        var everyone = create(alice(), "Everyone");
        var reply = create(bob(), "Reply", "public", localOnly);
        var quote = expectCreated(createRequest(bob(), "Quote").param("quoted_status_id", localOnly));
        mockMvc.perform(withToken(put("/api/v1/statuses/" + localOnly), alice())
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("status", "Still only here")
                        .param("local_only", "false"))
                .andExpect(status().isOk());

        for (var id : List.of(localOnly, reply, quote)) {
            mockMvc.perform(withToken(get("/api/v1/statuses/" + id), bob()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.local_only").value(true));
        }
        mockMvc.perform(withToken(get("/api/v1/statuses/" + everyone), bob()))
                .andExpect(jsonPath("$.local_only").value(false));
    }

    @Test
    void refusesALocalOnlyQuoteOfAStatusFromAnotherServer() throws Exception {
        var remote = remote(Visibility.PUBLIC);
        mockMvc.perform(createRequest(alice(), "Quote")
                        .param("quoted_status_id", remote.toString())
                        .param("local_only", "true"))
                .andExpect(status().isUnprocessableContent());
        mockMvc.perform(createRequest(alice(), "Quote").param("quoted_status_id", remote.toString()))
                .andExpect(status().isOk());
    }

    @Test
    void showsALocalOnlyStatusOnlyToAccountsLoggedInHere() throws Exception {
        var localOnly = expectCreated(createRequest(alice(), "Only here").param("local_only", "true"));
        var boost = expectCreated(withToken(post("/api/v1/statuses/" + localOnly + "/reblog"), bob()));
        var everyone = create(alice(), "Everyone");

        mockMvc.perform(get("/api/v1/statuses/" + localOnly)).andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/statuses/" + localOnly + "/context")).andExpect(status().isNotFound());
        expectIds(get(TIMELINE), everyone);
        expectIds(withToken(get(TIMELINE), carol()), everyone, localOnly);
        expectIds(get("/api/v1/accounts/" + aliceId() + "/statuses"), everyone);
        expectIds(withToken(get("/api/v1/accounts/" + aliceId() + "/statuses"), carol()), everyone, localOnly);
        expectIds(get("/api/v1/accounts/" + bobId() + "/statuses"));
        mockMvc.perform(withToken(get("/api/v1/statuses/" + boost), carol()))
                .andExpect(jsonPath("$.local_only").value(true))
                .andExpect(jsonPath("$.reblog.local_only").value(true));
    }

    // Reading

    @Test
    void linksEveryStatusWhateverItsVisibility() throws Exception {
        for (var visibility : List.of("public", "unlisted", "private", "direct")) {
            mockMvc.perform(createRequest(alice(), "Text").param("visibility", visibility))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.url").value(containsString("https://elysium.example/users/alice/statuses/")));
        }
    }

    @Test
    void linksARemoteStatusThatGaveNoPageToItsUri() throws Exception {
        var authorId = remoteAuthor();
        var uri = URI.create(actors.findById(authorId).orElseThrow().uri() + "/notes/" + UUID.randomUUID());
        var id = remoteStatuses.storeRemote(new RemoteStatus(
                uri, null, authorId, "<p>Hi</p>", null, null, Visibility.DIRECT, false, null, Instant.now(), null,
                Map.of(UUID.fromString(bobId()), true))).orElseThrow();
        mockMvc.perform(withToken(get("/api/v1/statuses/" + id), bob()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pleroma.local").value(false))
                .andExpect(jsonPath("$.pleroma.content['text/plain']").value("Hi"))
                .andExpect(jsonPath("$.url").value(uri.toString()));
    }

    @Test
    void givesABoostNoLinkOfItsOwn() throws Exception {
        var id = create(alice(), "Hello");
        var boost = expectCreated(withToken(post("/api/v1/statuses/" + id + "/reblog"), bob()));
        mockMvc.perform(withToken(get("/api/v1/statuses/" + boost), bob()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.url").value(nullValue()))
                .andExpect(jsonPath("$.reblog.url").value(containsString("https://elysium.example/users/alice/statuses/" + id)));
    }

    @Test
    void hidesPrivateAndDirectStatusesFromEveryoneButTheirAuthor() throws Exception {
        for (var visibility : List.of("private", "direct")) {
            var id = create(alice(), "Secret", visibility);
            var path = "/api/v1/statuses/" + id;
            mockMvc.perform(get(path))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error").value("Record not found"));
            mockMvc.perform(withToken(get(path), bob())).andExpect(status().isNotFound());
            mockMvc.perform(withToken(get(path), appToken())).andExpect(status().isNotFound());
            mockMvc.perform(withToken(get(path), alice())).andExpect(status().isOk());
            mockMvc.perform(get(path + "/history")).andExpect(status().isNotFound());
            mockMvc.perform(withToken(get(path + "/history"), bob())).andExpect(status().isNotFound());
            mockMvc.perform(withToken(get(path + "/history"), alice())).andExpect(status().isOk());
        }
    }

    @Test
    void malformedAndUnknownIdsAreNotFound() throws Exception {
        for (var id : List.of("nope", "1-1-1-1-1", UUID.randomUUID().toString())) {
            mockMvc.perform(get("/api/v1/statuses/" + id)).andExpect(status().isNotFound());
            mockMvc.perform(withToken(delete("/api/v1/statuses/" + id), alice())).andExpect(status().isNotFound());
            mockMvc.perform(get("/api/v1/accounts/" + id + "/statuses")).andExpect(status().isNotFound());
        }
    }

    // Mentions

    @Test
    void linksMentionsAndListsThem() throws Exception {
        var remote = actors.findById(remoteAuthor()).orElseThrow();
        var id = create(alice(), "hi @bob and @s@" + remote.domain());
        mockMvc.perform(get("/api/v1/statuses/" + id))
                .andExpect(jsonPath("$.content").value(containsString(
                        "<a href=\"https://elysium.example/users/bob\" class=\"u-url mention\" title=\"@bob@elysium.example\">")))
                .andExpect(jsonPath("$.content").value(containsString(
                        "<a href=\"" + remote.uri() + "\" class=\"u-url mention\" title=\"@s@" + remote.domain() + "\">")))
                .andExpect(jsonPath("$.mentions", hasSize(2)))
                .andExpect(jsonPath("$.mentions[?(@.acct == 'bob')].id").value(bobId()))
                .andExpect(jsonPath("$.mentions[?(@.acct == 'bob')].url").value("https://elysium.example/users/bob"))
                .andExpect(jsonPath("$.mentions[?(@.acct == 's@" + remote.domain() + "')].username").value("s"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"direct", "private"})
    void showsADirectOrFollowersOnlyStatusToTheAccountsItMentions(String visibility) throws Exception {
        // The mention only links an account that exists when the status is written.
        var bob = bob();
        var id = create(alice(), "@bob psst", visibility);
        var path = "/api/v1/statuses/" + id;
        mockMvc.perform(withToken(get(path), bob)).andExpect(status().isOk());
        mockMvc.perform(withToken(get(path), carol())).andExpect(status().isNotFound());
        mockMvc.perform(get(path)).andExpect(status().isNotFound());
        expectIds(withToken(get(HOME), bob()));
        expectIds(withToken(get(HOME), carol()));
        expectIds(withToken(get("/api/v1/accounts/" + aliceId() + "/statuses"), bob()), id);
        expectIds(withToken(get("/api/v1/accounts/" + aliceId() + "/statuses"), carol()));
    }

    @Test
    void showsDirectRepliesInAThreadOnlyToThoseTheyMention() throws Exception {
        var parent = create(alice(), "Start");
        var reply = create(bob(), "@alice just us", "direct", parent);
        expectContext(withToken(get(context(parent)), alice()), List.of(), List.of(reply));
        expectContext(withToken(get(context(parent)), carol()), List.of(), List.of());
        expectContext(get(context(parent)), List.of(), List.of());
    }

    @Test
    void showsARemoteStatusToAnAccountItWasSentToWithoutListingItAsMentioned() throws Exception {
        var authorId = remoteAuthor();
        var author = actors.findById(authorId).orElseThrow();
        var id = remoteStatuses.storeRemote(new RemoteStatus(
                URI.create(author.uri() + "/notes/" + UUID.randomUUID()), null, authorId, "<p>Hi</p>", null, null,
                Visibility.DIRECT, false, null, Instant.now(), null,
                Map.of(UUID.fromString(bobId()), true))).orElseThrow();
        mockMvc.perform(withToken(get("/api/v1/statuses/" + id), bob()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mentions", empty()));
        mockMvc.perform(withToken(get("/api/v1/statuses/" + id), carol())).andExpect(status().isNotFound());
        expectIds(withToken(get(HOME), bob()));
    }

    @Test
    void deletesAStatusWithMentions() throws Exception {
        var id = create(alice(), "@bob hi", "direct");
        mockMvc.perform(withToken(delete("/api/v1/statuses/" + id), alice())).andExpect(status().isOk());
        var bob = UUID.fromString(bobId());
        var deleted = events.stream(StatusDeleted.class).filter(event -> event.statusId().toString().equals(id)).findFirst();
        assertThat(deleted).hasValueSatisfying(event -> assertThat(event.mentioned()).containsExactly(bob));
        mockMvc.perform(withToken(get("/api/v1/statuses/" + id), bob())).andExpect(status().isNotFound());
    }

    // Editing

    @Test
    void editsFromJson() throws Exception {
        var id = create(alice(), "Hello");
        mockMvc.perform(withToken(put("/api/v1/statuses/" + id), alice())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"status": "Hello again", "spoiler_text": "Greeting", "media_ids": [], "poll": null}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.content").value("<p>Hello again</p>"))
                .andExpect(jsonPath("$.spoiler_text").value("Greeting"))
                .andExpect(jsonPath("$.sensitive").value(true))
                .andExpect(jsonPath("$.edited_at").isString());
        mockMvc.perform(get("/api/v1/statuses/" + id))
                .andExpect(jsonPath("$.content").value("<p>Hello again</p>"))
                .andExpect(jsonPath("$.edited_at").isString());
    }

    @Test
    void editsFromAFormAndKeepsTheLanguageAndSensitivityWhenTheyreMissing() throws Exception {
        var id = expectCreated(createRequest(alice(), "Hello").param("language", "en").param("sensitive", "true"));
        mockMvc.perform(withToken(put("/api/v1/statuses/" + id), alice())
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("status", "Hi")
                        .param("language", ""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").value("<p>Hi</p>"))
                .andExpect(jsonPath("$.language").value("en"))
                .andExpect(jsonPath("$.sensitive").value(true));
        mockMvc.perform(withToken(put("/api/v1/statuses/" + id), alice())
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("status", "Hi")
                        .param("language", "de")
                        .param("sensitive", "false"))
                .andExpect(jsonPath("$.language").value("de"))
                .andExpect(jsonPath("$.sensitive").value(false));
    }

    // Other languages

    @Test
    void createsAStatusInSeveralLanguagesFromJson() throws Exception {
        var id = expectCreated(jsonCreateRequest(alice(), """
                {"status": "Hello", "spoiler_text": "Careful", "language": "en",
                 "translations": {"fr": {"status": "Bonjour", "spoiler_text": "Attention"}, "de": {"status": "Hallo"}}}
                """));

        mockMvc.perform(get("/api/v1/statuses/" + id))
                .andExpect(jsonPath("$.content").value("<p>Hello</p>"))
                .andExpect(jsonPath("$.language").value("en"))
                .andExpect(jsonPath("$.translatable").value(true))
                .andExpect(jsonPath("$.translation_languages", contains("fr", "de")));
        mockMvc.perform(withToken(get("/api/v1/statuses/" + id + "/source"), alice()))
                .andExpect(jsonPath("$.language").value("en"))
                .andExpect(jsonPath("$.translations.fr.text").value("Bonjour"))
                .andExpect(jsonPath("$.translations.fr.spoiler_text").value("Attention"))
                .andExpect(jsonPath("$.translations.de.spoiler_text").value(""));
    }

    @Test
    void createsAStatusInSeveralLanguagesFromAForm() throws Exception {
        mockMvc.perform(createRequest(alice(), "Hello")
                        .param("language", "en")
                        .param("translations[fr][status]", "Bonjour"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.translation_languages", contains("fr")));
    }

    @Test
    void aStatusInOneLanguageIsntTranslatable() throws Exception {
        mockMvc.perform(createRequest(alice(), "Hello").param("language", "en"))
                .andExpect(jsonPath("$.translatable").value(false))
                .andExpect(jsonPath("$.translation_languages", empty()));
    }

    @ParameterizedTest
    @MethodSource("translationsItCantHave")
    void refusesTranslationsItCantHave(String body) throws Exception {
        mockMvc.perform(jsonCreateRequest(alice(), body))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error").value(startsWith("Validation failed")));
    }

    static Stream<String> translationsItCantHave() {
        var tooMany = IntStream.range(0, StatusService.MAX_TRANSLATIONS + 1)
                .mapToObj(i -> "\"x" + (char) ('a' + i) + "\": {\"status\": \"Hi\"}")
                .collect(Collectors.joining(", ", "{", "}"));
        return Stream.of(
                "{\"status\": \"Hello\", \"translations\": {\"fr\": {\"status\": \"Bonjour\"}}}",
                "{\"status\": \"Hello\", \"language\": \"en\", \"translations\": {\"EN\": {\"status\": \"Hi\"}}}",
                "{\"status\": \"Hello\", \"language\": \"en\", \"translations\": {\"fr\": {\"status\": \"A\"},"
                        + " \"FR\": {\"status\": \"B\"}}}",
                "{\"status\": \"Hello\", \"language\": \"en\", \"translations\": {\"fr\": {\"status\": \" \"}}}",
                "{\"status\": \"Hello\", \"language\": \"en\", \"translations\": {\"no language\": {\"status\": \"Hi\"}}}",
                "{\"status\": \"Hello\", \"language\": \"en\", \"translations\": {\"fr\": \"Bonjour\"}}",
                "{\"status\": \"Hello\", \"language\": \"en\", \"translations\": [\"Bonjour\"]}",
                "{\"status\": \"Hello\", \"language\": \"en\", \"translations\": " + tooMany + "}");
    }

    @Test
    void changingOnlyTheOtherLanguagesIsntAnEditButIsSent() throws Exception {
        var id = expectCreated(createRequest(alice(), "Hello")
                .param("language", "en")
                .param("translations[fr][status]", "Bonjour"));

        mockMvc.perform(withToken(put("/api/v1/statuses/" + id), alice())
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("status", "Hello")
                        .param("translations[de][status]", "Hallo"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.edited_at").value(nullValue()))
                .andExpect(jsonPath("$.translation_languages", contains("de")));

        assertThat(events.stream(StatusEdited.class).filter(event -> event.statusId().toString().equals(id))).isEmpty();
        assertThat(events.stream(StatusNoteChanged.class).filter(event -> event.statusId().toString().equals(id)))
                .hasSize(1);
        mockMvc.perform(get("/api/v1/statuses/" + id + "/history")).andExpect(jsonPath("$", hasSize(1)));
    }

    @Test
    void anEditKeepsTheOtherLanguagesUnlessGivenThem() throws Exception {
        var id = expectCreated(createRequest(alice(), "Hello")
                .param("language", "en")
                .param("translations[fr][status]", "Bonjour"));

        mockMvc.perform(withToken(put("/api/v1/statuses/" + id), alice())
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("status", "Hello again"))
                .andExpect(jsonPath("$.translation_languages", contains("fr")));
        // Its own language can't become one it already has as another.
        mockMvc.perform(withToken(put("/api/v1/statuses/" + id), alice())
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("status", "Bonjour")
                        .param("language", "fr"))
                .andExpect(status().isUnprocessableContent());
        mockMvc.perform(withToken(put("/api/v1/statuses/" + id), alice())
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("status", "Hello again")
                        .param("translations", ""))
                .andExpect(jsonPath("$.translatable").value(false));
    }

    @Test
    void translatesIntoALanguageTheAuthorWroteItIn() throws Exception {
        var id = expectCreated(jsonCreateRequest(alice(), """
                {"status": "Hello", "language": "en", "spoiler_text": "Careful", "poll": {"options": ["Yes", "No"],
                 "expires_in": 3600}, "translations": {"fr": {"status": "Bonjour", "spoiler_text": "Attention"},
                 "pt-BR": {"status": "Oi"}}}
                """));
        var path = "/api/v1/statuses/" + id + "/translate";

        mockMvc.perform(withToken(post(path), bob()).contentType(MediaType.APPLICATION_JSON).content("{\"lang\": \"fr\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").value("<p>Bonjour</p>"))
                .andExpect(jsonPath("$.spoiler_text").value("Attention"))
                .andExpect(jsonPath("$.detected_source_language").value("en"))
                .andExpect(jsonPath("$.language").value("fr"))
                .andExpect(jsonPath("$.provider").value("elysium.example"))
                .andExpect(jsonPath("$.poll.options[*].title", contains("Yes", "No")))
                .andExpect(jsonPath("$.media_attachments", empty()));
        mockMvc.perform(withToken(post(path), bob()).param("lang", "pt"))
                .andExpect(jsonPath("$.content").value("<p>Oi</p>"))
                .andExpect(jsonPath("$.spoiler_text").value("Careful"));
        mockMvc.perform(withToken(post(path), bob()).header("Accept-Language", "ja, pt-BR;q=0.8"))
                .andExpect(jsonPath("$.language").value("pt-BR"));
        mockMvc.perform(withToken(post(path), bob()))
                .andExpect(jsonPath("$.language").value("fr"));
        mockMvc.perform(withToken(post(path), bob()).param("lang", "ja"))
                .andExpect(status().isUnprocessableContent());
    }

    @Test
    void cantTranslateAStatusInOneLanguage() throws Exception {
        var id = create(alice(), "Hello");

        mockMvc.perform(withToken(post("/api/v1/statuses/" + id + "/translate"), bob()))
                .andExpect(status().isForbidden());
        mockMvc.perform(withToken(post("/api/v1/statuses/" + UUID.randomUUID() + "/translate"), bob()))
                .andExpect(status().isNotFound());
    }

    @Test
    void anEditThatChangesNothingDoesNothing() throws Exception {
        var id = create(alice(), "Hello");
        mockMvc.perform(withToken(put("/api/v1/statuses/" + id), alice())
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("status", "Hello "))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.edited_at").value(nullValue()));
        assertThat(events.stream(StatusEdited.class).filter(event -> event.statusId().toString().equals(id))).isEmpty();
        mockMvc.perform(get("/api/v1/statuses/" + id + "/history")).andExpect(jsonPath("$", hasSize(1)));
    }

    @Test
    void cannotEditAnotherUsersStatusOrABoost() throws Exception {
        var id = create(alice(), "Hello");
        mockMvc.perform(withToken(put("/api/v1/statuses/" + id), bob())
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("status", "Mine now"))
                .andExpect(status().isNotFound());
        var boost = expectCreated(withToken(post("/api/v1/statuses/" + id + "/reblog"), bob()));
        mockMvc.perform(withToken(put("/api/v1/statuses/" + boost), bob())
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("status", "Mine now"))
                .andExpect(status().isNotFound());
        mockMvc.perform(withToken(put("/api/v1/statuses/not-an-id"), bob())
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("status", "Mine now"))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/statuses/" + id)).andExpect(jsonPath("$.content").value("<p>Hello</p>"));
    }

    @Test
    void refusesAnEditThatBreaksTheRules() throws Exception {
        var id = create(alice(), "Hello");
        mockMvc.perform(withToken(put("/api/v1/statuses/" + id), alice())
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("status", " "))
                .andExpect(status().isUnprocessableContent());
        mockMvc.perform(withToken(put("/api/v1/statuses/" + id), alice())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\": \"Hi\", \"media_ids\": [\"1\"]}"))
                .andExpect(status().isUnprocessableContent());
        mockMvc.perform(withToken(put("/api/v1/statuses/" + id), alice())
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("status", "x".repeat(5001)))
                .andExpect(status().isUnprocessableContent());
        mockMvc.perform(get("/api/v1/statuses/" + id)).andExpect(jsonPath("$.edited_at").value(nullValue()));
    }

    @Test
    void anEditKeepsTheStatusForTheAccountsItNoLongerMentions() throws Exception {
        var carolId = actorId("carol");
        var id = create(alice(), "@bob psst", "direct");
        edit(alice(), id, "@carol psst");
        mockMvc.perform(withToken(get("/api/v1/statuses/" + id), bob()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mentions", hasSize(1)))
                .andExpect(jsonPath("$.mentions[0].acct").value("carol"));
        mockMvc.perform(withToken(get("/api/v1/statuses/" + id), carol())).andExpect(status().isOk());
        var edited = events.stream(StatusEdited.class).filter(event -> event.statusId().toString().equals(id)).toList();
        assertThat(edited).singleElement()
                .satisfies(event -> assertThat(event.addedMentions()).containsExactly(UUID.fromString(carolId)));
    }

    @Test
    void givesTheSourceOnlyToTheAuthor() throws Exception {
        var id = expectCreated(createRequest(alice(), "See https://a.example").param("spoiler_text", "Link"));
        mockMvc.perform(withToken(get("/api/v1/statuses/" + id + "/source"), alice()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.text").value("See https://a.example"))
                .andExpect(jsonPath("$.spoiler_text").value("Link"));
        mockMvc.perform(withToken(get("/api/v1/statuses/" + id + "/source"), bob())).andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/statuses/" + id + "/source")).andExpect(status().isUnauthorized());
    }

    @Test
    void rendersMarkdownAndKeepsItThroughEdits() throws Exception {
        var id = expectCreated(createRequest(alice(), "**Hi** @bob\n\n`@carol #code` #real")
                .param("content_type", "text/markdown"));
        mockMvc.perform(withToken(get("/api/v1/statuses/" + id), alice()))
                .andExpect(jsonPath("$.content").value(startsWith("<p><strong>Hi</strong> <span class=\"h-card\"")))
                .andExpect(jsonPath("$.content").value(containsString("<code>@carol #code</code>")))
                .andExpect(jsonPath("$.pleroma.content['text/plain']").value(startsWith("Hi ")))
                .andExpect(jsonPath("$.mentions[*].username").value(contains("bob")))
                .andExpect(jsonPath("$.tags[*].name").value(contains("real")));
        mockMvc.perform(withToken(get("/api/v1/statuses/" + id + "/source"), alice()))
                .andExpect(jsonPath("$.content_type").value("text/markdown"));

        edit(alice(), id, "*Still* Markdown");
        mockMvc.perform(withToken(get("/api/v1/statuses/" + id), alice()))
                .andExpect(jsonPath("$.content").value("<p><em>Still</em> Markdown</p>"));

        mockMvc.perform(withToken(put("/api/v1/statuses/" + id), alice())
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("status", "*Still* Markdown")
                        .param("content_type", "text/plain"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").value("<p>*Still* Markdown</p>"));
        mockMvc.perform(withToken(get("/api/v1/statuses/" + id + "/source"), alice()))
                .andExpect(jsonPath("$.content_type").value("text/plain"));
    }

    @Test
    void refusesAContentTypeItCanNotRender() throws Exception {
        mockMvc.perform(createRequest(alice(), "<b>Hi</b>").param("content_type", "text/html"))
                .andExpect(status().isUnprocessableContent());
        var id = expectCreated(createRequest(alice(), "*Hi*").param("content_type", ""));
        mockMvc.perform(withToken(get("/api/v1/statuses/" + id + "/source"), alice()))
                .andExpect(jsonPath("$.content_type").value("text/plain"));
    }

    @Test
    void listsEachVersionOldestFirst() throws Exception {
        var id = create(alice(), "One");
        edit(alice(), id, "Two");
        edit(alice(), id, "Three");
        var body = mockMvc.perform(get("/api/v1/statuses/" + id + "/history"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(3)))
                .andExpect(jsonPath("$[0].content").value("<p>One</p>"))
                .andExpect(jsonPath("$[1].content").value("<p>Two</p>"))
                .andExpect(jsonPath("$[2].content").value("<p>Three</p>"))
                .andExpect(jsonPath("$[2].account.username").value("alice"))
                .andExpect(jsonPath("$[2].media_attachments", empty()))
                .andReturn().getResponse().getContentAsString();
        List<String> times = JsonPath.read(body, "$[*].created_at");
        assertThat(times).isSorted().doesNotHaveDuplicates();
        var current = mockMvc.perform(get("/api/v1/statuses/" + id)).andReturn().getResponse().getContentAsString();
        assertThat(times.getLast()).isEqualTo(JsonPath.read(current, "$.edited_at"));
    }

    @Test
    void keepsTheVersionsThatARemoteEditReplaced() throws Exception {
        var authorId = remoteAuthor();
        var id = remoteStatus(authorId, Visibility.PUBLIC, null);
        var uri = statuses.findVisible(id, Optional.empty()).orElseThrow().uri();
        var edit = Instant.now().plusSeconds(1);
        remoteStatuses.updateRemote(new RemoteEdit(uri, authorId, "<p>Edited</p>", null, null, false, edit));
        // Older, so it's ignored and keeps nothing.
        remoteStatuses.updateRemote(new RemoteEdit(uri, authorId, "<p>Old</p>", null, null, false, edit.minusMillis(500)));
        mockMvc.perform(get("/api/v1/statuses/" + id + "/history"))
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].content").value("<p>Hi</p>"))
                .andExpect(jsonPath("$[1].content").value("<p>Edited</p>"));
    }

    @Test
    void keepsOnlyTheLatestVersions() throws Exception {
        var authorId = remoteAuthor();
        var id = remoteStatus(authorId, Visibility.PUBLIC, null);
        var uri = statuses.findVisible(id, Optional.empty()).orElseThrow().uri();
        var start = Instant.now();
        for (var edit = 1; edit <= 55; edit++) {
            remoteStatuses.updateRemote(new RemoteEdit(
                    uri, authorId, "<p>Edit " + edit + "</p>", null, null, false, start.plusSeconds(edit)));
        }
        mockMvc.perform(get("/api/v1/statuses/" + id + "/history"))
                .andExpect(jsonPath("$", hasSize(50)))
                .andExpect(jsonPath("$[0].content").value("<p>Edit 6</p>"))
                .andExpect(jsonPath("$[49].content").value("<p>Edit 55</p>"));
    }

    private void edit(String token, String id, String text) throws Exception {
        mockMvc.perform(withToken(put("/api/v1/statuses/" + id), token)
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("status", text))
                .andExpect(status().isOk());
    }

    // Fetching multiple statuses

    @Test
    void fetchesMultipleStatusesByIdInRequestedOrder() throws Exception {
        var first = create(alice(), "First", "public");
        var second = create(alice(), "Second", "unlisted");
        var third = remote(Visibility.PUBLIC).toString();

        mockMvc.perform(get("/api/v1/statuses"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", empty()));

        expectIds(get("/api/v1/statuses")
                        .param("id[]", third, "not-a-uuid", first, UUID.randomUUID().toString(),
                                first.toUpperCase(Locale.ROOT))
                        .param("id", second, third),
                third, first, second);

        expectIds(withToken(get("/api/v1/statuses").param("id[]", first, second), appToken()), first, second);
    }

    @Test
    void fetchesMultipleStatusesRespectingVisibilityAndAuth() throws Exception {
        var gina = token("gina", "read write");
        var ginaId = actorId("gina");
        var publicId = create(alice(), "Public", "public");
        var followersOnlyId = create(alice(), "Followers only", "private");
        var directMentionId = create(alice(), "@bob secret", "direct");
        var directOtherId = create(alice(), "@gina secret", "direct");
        var localOnlyId = expectCreated(createRequest(alice(), "Local only").param("local_only", "true"));
        var hiddenBoostId = JsonPath.<String>read(
                mockMvc.perform(withToken(post("/api/v1/statuses/" + followersOnlyId + "/reblog"), alice()))
                        .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(),
                "$.id");
        var visibleBoostId = JsonPath.<String>read(
                mockMvc.perform(withToken(post("/api/v1/statuses/" + publicId + "/reblog"), bob()))
                        .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(),
                "$.id");
        mockMvc.perform(withToken(post("/api/v1/statuses/" + publicId + "/favourite"), bob()))
                .andExpect(status().isOk());

        var suspendedAuthor = remoteAuthor();
        var suspendedStatusId = remoteStatus(suspendedAuthor, Visibility.PUBLIC, null).toString();
        actors.suspend(suspendedAuthor);

        var limitedAuthor = remoteAuthor();
        var limitedStatusId = remoteStatus(limitedAuthor, Visibility.PUBLIC, null).toString();
        actors.setLimited(limitedAuthor, true);

        // Anonymous callers only see public and unlisted non-local-only statuses from active authors.
        expectIds(get("/api/v1/statuses")
                        .param("id[]", publicId, followersOnlyId, directMentionId, directOtherId, localOnlyId,
                                hiddenBoostId, visibleBoostId, suspendedStatusId, limitedStatusId),
                publicId, visibleBoostId, limitedStatusId);

        // App token has no user, so it sees the same set as anonymous.
        expectIds(withToken(get("/api/v1/statuses")
                        .param("id[]", publicId, followersOnlyId, localOnlyId), appToken()),
                publicId);

        // Bob sees public, mentioned direct, local-only, visible boost, and limited author; not unfollowed private.
        mockMvc.perform(withToken(get("/api/v1/statuses")
                        .param("id[]", publicId, followersOnlyId, directMentionId, directOtherId, localOnlyId,
                                hiddenBoostId, visibleBoostId, suspendedStatusId, limitedStatusId), bob()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id",
                        contains(publicId, directMentionId, localOnlyId, visibleBoostId, limitedStatusId)))
                .andExpect(jsonPath("$[0].favourited").value(true))
                .andExpect(jsonPath("$[0].reblogged").value(true));

        // Once bob follows alice, bob sees alice's followers-only status and its boost.
        follow(bobId(), aliceId(), "accepted");
        expectIds(withToken(get("/api/v1/statuses").param("id[]", followersOnlyId, hiddenBoostId), bob()),
                followersOnlyId, hiddenBoostId);

        // If gina blocks bob, bob cannot fetch gina's status; if bob blocks gina, bob still can by ID.
        var ginaStatusId = create(gina, "From gina", "public");
        mockMvc.perform(withToken(post("/api/v1/accounts/" + bobId() + "/block"), gina))
                .andExpect(status().isOk());
        try {
            expectIds(withToken(get("/api/v1/statuses").param("id[]", publicId, ginaStatusId), bob()), publicId);
        } finally {
            mockMvc.perform(withToken(post("/api/v1/accounts/" + bobId() + "/unblock"), gina))
                    .andExpect(status().isOk());
        }

        mockMvc.perform(withToken(post("/api/v1/accounts/" + ginaId + "/block"), bob()))
                .andExpect(status().isOk());
        try {
            expectIds(withToken(get("/api/v1/statuses").param("id[]", ginaStatusId), bob()), ginaStatusId);
        } finally {
            mockMvc.perform(withToken(post("/api/v1/accounts/" + ginaId + "/unblock"), bob()))
                    .andExpect(status().isOk());
        }

        // Token scope and validity checks.
        mockMvc.perform(withToken(get("/api/v1/statuses").param("id[]", publicId), "not-a-token"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(withToken(get("/api/v1/statuses").param("id[]", publicId), token("alice", "write:statuses")))
                .andExpect(status().isForbidden());
    }

    @Test
    void rejectsMoreThanTwentyStatusIds() throws Exception {
        var id = create(alice(), "Only one");

        var atLimit = get("/api/v1/statuses").param("id[]", id);
        for (var i = 1; i < 20; i++) {
            atLimit.param("id[]", UUID.randomUUID().toString());
        }
        expectIds(atLimit, id);

        // Duplicates are deduplicated before the limit check.
        var repeated = get("/api/v1/statuses");
        for (var i = 0; i < 25; i++) {
            repeated.param("id[]", id);
        }
        expectIds(repeated, id);

        var tooMany = get("/api/v1/statuses");
        for (var i = 0; i < 21; i++) {
            tooMany.param("id[]", "id-" + i);
        }
        mockMvc.perform(tooMany)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error").value(startsWith("Validation failed")));
    }

    // Deleting

    @Test
    void onlyTheAuthorDeletesAStatusAndOnlyOnceReturningTheSourceText() throws Exception {
        var id = create(alice(), "See https://a.example & more");
        mockMvc.perform(withToken(delete("/api/v1/statuses/" + id), bob())).andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/statuses/" + id)).andExpect(status().isOk());
        assertThat(tombstones(id)).isZero();
        assertThat(deletedEvents(id)).isZero();

        mockMvc.perform(withToken(delete("/api/v1/statuses/" + id), alice()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.text").value("See https://a.example & more"));
        mockMvc.perform(get("/api/v1/statuses/" + id)).andExpect(status().isNotFound());
        mockMvc.perform(withToken(delete("/api/v1/statuses/" + id), alice())).andExpect(status().isNotFound());
        assertThat(tombstones(id)).isEqualTo(1);
        assertThat(deletedEvents(id)).isEqualTo(1);
    }

    private long tombstones(String id) {
        return jdbc.sql("SELECT count(*) FROM status_tombstone WHERE status_id = :id::uuid")
                .param("id", id)
                .query(Long.class)
                .single();
    }

    /**
     * Counts what was published rather than what's stored, because an event's row is gone once its listeners finish.
     */
    private long deletedEvents(String id) {
        return events.stream(StatusDeleted.class).filter(event -> event.statusId().toString().equals(id)).count();
    }

    // Authorization

    @Test
    void aTokenOnAPublicPathHasToBeValidAndAllowReading() throws Exception {
        var id = create(alice(), "Hello");
        mockMvc.perform(withToken(get("/api/v1/instance"), "not-a-token")).andExpect(status().isUnauthorized());
        var writeOnly = token("alice", "write");
        for (var path : List.of("/api/v1/statuses/" + id, TIMELINE, "/api/v1/accounts/" + aliceId() + "/statuses")) {
            mockMvc.perform(withToken(get(path), "not-a-token")).andExpect(status().isUnauthorized());
            mockMvc.perform(withToken(get(path), writeOnly))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.error").value("This action is outside the authorized scopes"));
            mockMvc.perform(withToken(get(path), token("alice", "read:statuses"))).andExpect(status().isOk());
        }
    }

    @Test
    void writingRequiresAWriteScopedUserToken() throws Exception {
        var readOnly = token("alice", "read");
        mockMvc.perform(createRequest(readOnly, "Hello")).andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/statuses")
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("status", "Hello"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(createRequest(appToken(), "Hello"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error").value("This method requires an authenticated user"));

        var id = create(alice(), "Hello");
        mockMvc.perform(withToken(delete("/api/v1/statuses/" + id), readOnly)).andExpect(status().isForbidden());
        mockMvc.perform(delete("/api/v1/statuses/" + id)).andExpect(status().isUnauthorized());
        mockMvc.perform(withToken(delete("/api/v1/statuses/" + id), appToken()))
                .andExpect(status().isUnprocessableContent());
    }

    // Replies

    @Test
    void aReplyJoinsItsParentsThreadIsCountedAndStaysAReplyOnceItsParentIsDeleted() throws Exception {
        var parent = create(alice(), "Parent");
        var reply = create(bob(), "Reply", "public", parent);

        mockMvc.perform(get("/api/v1/statuses/" + reply))
                .andExpect(jsonPath("$.in_reply_to_id").value(parent))
                .andExpect(jsonPath("$.pleroma.parent_visible").value(true))
                .andExpect(jsonPath("$.pleroma.in_reply_to_account_acct").value("alice"))
                .andExpect(jsonPath("$.in_reply_to_account_id").value(aliceId()));
        assertThat(jdbc.sql("SELECT count(DISTINCT thread_id) FROM status WHERE id IN (:ids)")
                .param("ids", List.of(UUID.fromString(parent), UUID.fromString(reply))).query(Long.class).single())
                .as("threads of the parent and its reply").isEqualTo(1);
        assertThat(events.stream(StatusThreadsMerged.class)).isEmpty();
        mockMvc.perform(get("/api/v1/statuses/" + parent)).andExpect(jsonPath("$.replies_count").value(1));

        create(bob(), "Another reply", "unlisted", parent);
        create(bob(), "Hidden reply", "private", parent);
        mockMvc.perform(get("/api/v1/statuses/" + parent)).andExpect(jsonPath("$.replies_count").value(2));

        mockMvc.perform(withToken(delete("/api/v1/statuses/" + parent), alice()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.replies_count").value(2));
        mockMvc.perform(get("/api/v1/statuses/" + reply))
                .andExpect(jsonPath("$.in_reply_to_id").value(nullValue()))
                .andExpect(jsonPath("$.in_reply_to_account_id").value(aliceId()));
        mockMvc.perform(get("/api/v1/accounts/" + bobId() + "/statuses").param("exclude_replies", "true"))
                .andExpect(jsonPath("$", empty()));
    }

    /**
     * pleroma-fe only shows the statuses in a thread that share one, and shows nothing without it.
     */
    @Test
    void givesEveryStatusInAThreadTheSameConversationId() throws Exception {
        var parent = create(alice(), "Parent");
        var conversation = conversationId(parent);
        assertThat(conversation).isNotNegative();

        var reply = create(bob(), "Reply", "public", parent);
        mockMvc.perform(get(context(parent)))
                .andExpect(jsonPath("$.descendants[0].id").value(reply))
                .andExpect(jsonPath("$.descendants[0].pleroma.conversation_id").value(conversation));
        assertThat(conversationId(create(alice(), "Nested", "public", reply))).isEqualTo(conversation);
        assertThat(conversationId(create(alice(), "Another thread"))).isNotEqualTo(conversation);

        var boost = expectCreated(withToken(post("/api/v1/statuses/" + parent + "/reblog"), bob()));
        assertThat(conversationId(boost)).as("a boost's own").isNotEqualTo(conversation);
        mockMvc.perform(get("/api/v1/statuses/" + boost))
                .andExpect(jsonPath("$.reblog.pleroma.conversation_id").value(conversation));
    }

    @Test
    void cannotReplyToAStatusTheAuthorCannotSee() throws Exception {
        var hidden = create(alice(), "Secret", "private");
        for (var parent : List.of(hidden, UUID.randomUUID().toString(), "nope")) {
            mockMvc.perform(createRequest(bob(), "Reply").param("in_reply_to_id", parent))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error").value("Record not found"));
        }
        expectCreated(createRequest(alice(), "Own reply").param("in_reply_to_id", hidden));
    }

    @Test
    void aReplyStaysAReplyAfterTheParentsAuthorIsDeleted() throws Exception {
        var parent = create(token("carol", "read write"), "Parent");
        var reply = create(bob(), "Reply", "public", parent);
        jdbc.sql("DELETE FROM actor WHERE username = 'carol'").update();

        mockMvc.perform(get("/api/v1/statuses/" + reply))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.in_reply_to_id").value(nullValue()))
                .andExpect(jsonPath("$.in_reply_to_account_id").value(nullValue()));
        mockMvc.perform(get(TIMELINE)).andExpect(jsonPath("$", empty()));
        mockMvc.perform(get("/api/v1/accounts/" + bobId() + "/statuses").param("exclude_replies", "true"))
                .andExpect(jsonPath("$", empty()));
        mockMvc.perform(get("/api/v1/accounts/" + bobId() + "/statuses")).andExpect(jsonPath("$", hasSize(1)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"private", "direct"})
    void aReplyDoesNotNameTheAuthorOfAHiddenParentOnceItsDeleted(String visibility) throws Exception {
        var hidden = create(alice(), "@bob Secret", visibility);
        follow(bobId(), aliceId(), "accepted");
        var reply = create(bob(), "Public reply", "public", hidden);
        var ownReply = create(alice(), "Own reply", "public", hidden);

        mockMvc.perform(withToken(delete("/api/v1/statuses/" + hidden), alice())).andExpect(status().isOk());

        for (var request : List.of(get("/api/v1/statuses/" + reply), withToken(get("/api/v1/statuses/" + reply), bob()))) {
            mockMvc.perform(request)
                    .andExpect(jsonPath("$.in_reply_to_id").value(nullValue()))
                    .andExpect(jsonPath("$.in_reply_to_account_id").value(nullValue()));
        }
        mockMvc.perform(get("/api/v1/statuses/" + ownReply))
                .andExpect(jsonPath("$.in_reply_to_id").value(nullValue()))
                .andExpect(jsonPath("$.in_reply_to_account_id").value(aliceId()));
        mockMvc.perform(get("/api/v1/accounts/" + aliceId() + "/statuses").param("exclude_replies", "true"))
                .andExpect(jsonPath("$[*].id", hasItem(ownReply)));
    }

    @Test
    void aReplyOnlyNamesAParentTheViewerCanSee() throws Exception {
        var hidden = create(alice(), "Secret", "private");
        var reply = create(alice(), "Public reply", "public", hidden);
        follow(bobId(), aliceId(), "accepted");

        for (var token : List.of(alice(), bob())) {
            mockMvc.perform(withToken(get("/api/v1/statuses/" + reply), token))
                    .andExpect(jsonPath("$.in_reply_to_id").value(hidden))
                    .andExpect(jsonPath("$.in_reply_to_account_id").value(aliceId()));
        }
        for (var request : List.of(get("/api/v1/statuses/" + reply), withToken(get("/api/v1/statuses/" + reply), carol()))) {
            mockMvc.perform(request)
                    .andExpect(jsonPath("$.pleroma.parent_visible").value(false))
                    .andExpect(jsonPath("$.pleroma.in_reply_to_account_acct").value(nullValue()))
                    .andExpect(jsonPath("$.in_reply_to_id").value(nullValue()))
                    .andExpect(jsonPath("$.in_reply_to_account_id").value(nullValue()));
        }
        mockMvc.perform(get(TIMELINE))
                .andExpect(jsonPath("$[0].id").value(reply))
                .andExpect(jsonPath("$[0].in_reply_to_id").value(nullValue()));

        var boost = mockMvc.perform(withToken(post("/api/v1/statuses/" + reply + "/reblog"), carol()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        mockMvc.perform(withToken(get("/api/v1/statuses/" + JsonPath.read(boost, "$.id")), carol()))
                .andExpect(jsonPath("$.reblog.in_reply_to_id").value(nullValue()))
                .andExpect(jsonPath("$.reblog.in_reply_to_account_id").value(nullValue()));
    }

    @Test
    void leavesOutStatusesWhoseAuthorCannotBeLoaded() throws Exception {
        var orphan = create(token("dave", "read write"), "Orphan");
        var kept = create(bob(), "Kept");
        var older = create(token("dave", "read write"), "Older orphan");
        // As if dave's account were deleted between reading the statuses and loading their authors.
        HiddenAuthors.username = "dave";
        try {
            expectIds(get(TIMELINE), kept);
            mockMvc.perform(get("/api/v1/statuses/" + orphan)).andExpect(status().isNotFound());
            // The page is full before statuses are left out, so it still links to whatever is older.
            mockMvc.perform(get(TIMELINE).param("limit", "1"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$", empty()))
                    .andExpect(header().string("Link", containsString("max_id=" + older)));
        } finally {
            HiddenAuthors.username = null;
        }
    }

    // Lists

    @Test
    void publicTimelineOnlyShowsPublicStatusesAndNoRepliesToOthers() throws Exception {
        var visible = create(alice(), "Public");
        create(alice(), "Unlisted", "unlisted");
        create(alice(), "Private", "private");
        create(alice(), "Direct", "direct");
        create(bob(), "Reply to someone else", "public", visible);
        var selfReply = create(alice(), "Reply to self", "public", visible);

        mockMvc.perform(get(TIMELINE))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].id").value(selfReply))
                .andExpect(jsonPath("$[1].id").value(visible));
    }

    @Test
    void publicTimelineFiltersByServer() throws Exception {
        var local = create(alice(), "Public");
        var remote = remote(Visibility.PUBLIC).toString();
        expectIds(get(TIMELINE), remote, local);
        expectIds(get(TIMELINE).param("local", "true"), local);
        expectIds(get(TIMELINE).param("remote", "true"), remote);
        expectIds(get(TIMELINE).param("local", "true").param("remote", "true"), local);
        mockMvc.perform(get(TIMELINE).param("remote", "true"))
                .andExpect(header().string("Link", containsString("remote=true")));
        mockMvc.perform(get(TIMELINE).param("only_media", "false")).andExpect(jsonPath("$", hasSize(2)));
    }

    @Test
    void publicAndTagTimelinesLeaveOutLimitedAccountsEvenForTheirFollowers() throws Exception {
        var alice = actors.findLocalByUsername("alice").orElseThrow();
        var bob = actors.findLocalByUsername("bob").orElseThrow();
        var limited = create(alice(), "Quiet #limits");
        var kept = create(bob(), "Loud #limits");
        var remote = remote(Visibility.PUBLIC);
        var remoteHost = jdbc.sql("SELECT a.domain FROM status s JOIN actor a ON a.id = s.actor_id WHERE s.id = :id")
                .param("id", remote).query(String.class).single();
        follow(bob.id().toString(), alice.id().toString(), "accepted");

        actors.setLimited(alice.id(), true);
        jdbc.sql("INSERT INTO domain_block (id, domain, severity) VALUES (:id, :domain, 'silence')")
                .param("id", UUID.randomUUID()).param("domain", remoteHost).update();

        expectIds(get(TIMELINE), kept);
        expectIds(withToken(get(TIMELINE), bob()), kept);
        expectIds(get("/api/v1/timelines/tag/limits"), kept);
        // Its followers still see it at home, and anyone can on its profile.
        mockMvc.perform(withToken(get(HOME), bob())).andExpect(jsonPath("$[*].id", hasItem(limited)));
        expectIds(get("/api/v1/accounts/" + alice.id() + "/statuses"), limited);
    }

    @Test
    void showsAStatusFromAnotherServerAndListsItUnderItsAuthor() throws Exception {
        var id = remote(Visibility.PUBLIC);

        mockMvc.perform(get("/api/v1/statuses/" + id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").value("<p>From afar</p>"))
                .andExpect(jsonPath("$.uri").value(containsString("/notes/")))
                .andExpect(jsonPath("$.url").value(containsString("/@s/")))
                .andExpect(jsonPath("$.account.acct").value(containsString("s@")));
        var authorId = jdbc.sql("SELECT actor_id FROM status WHERE id = :id").param("id", id).query(UUID.class).single();

        expectIds(get("/api/v1/accounts/" + authorId + "/statuses"), id.toString());
    }

    // Context

    @Test
    void contextListsAncestorsOldestFirstAndDescendantsDepthFirst() throws Exception {
        var root = create(alice(), "Root");
        var first = create(bob(), "First", "public", root);
        var nested = create(alice(), "Nested", "unlisted", first);
        var second = create(bob(), "Second", "public", root);
        var deeper = create(bob(), "Deeper", "public", nested);

        expectContext(get(context(root)), List.of(), List.of(first, nested, deeper, second));
        expectContext(get(context(nested)), List.of(root, first), List.of(deeper));
        expectContext(withToken(get(context(second)), alice()), List.of(root), List.of());
    }

    @Test
    void contextLeavesOutWhatTheViewerCantSee() throws Exception {
        var root = create(alice(), "Root");
        var followersOnly = create(bob(), "Followers only", "private", root);
        var direct = create(bob(), "Direct", "direct", root);
        var ivan = token("ivan", "read write");
        var suspended = create(ivan, "Suspended", "public", root);

        expectContext(get(context(root)), List.of(), List.of(suspended));
        expectContext(withToken(get(context(root)), bob()), List.of(), List.of(followersOnly, direct, suspended));
        follow(aliceId(), bobId(), "accepted");
        expectContext(withToken(get(context(root)), alice()), List.of(), List.of(followersOnly, suspended));
        jdbc.sql("UPDATE actor SET suspended_at = now() WHERE username = 'ivan'").update();
        try {
            expectContext(get(context(root)), List.of(), List.of());
        } finally {
            jdbc.sql("UPDATE actor SET suspended_at = NULL WHERE username = 'ivan'").update();
        }
        mockMvc.perform(get(context(followersOnly))).andExpect(status().isNotFound());
        mockMvc.perform(get(context("not-a-uuid"))).andExpect(status().isNotFound());
    }

    @Test
    void contextEndsALoopOfReplies() throws Exception {
        var author = remoteAuthor();
        var first = remoteStatus(author, Visibility.PUBLIC, null);
        var second = remoteStatus(author, Visibility.PUBLIC, null);
        jdbc.sql("UPDATE status SET reply = true, in_reply_to_id = :parent WHERE id = :id")
                .param("parent", second).param("id", first).update();
        jdbc.sql("UPDATE status SET reply = true, in_reply_to_id = :parent WHERE id = :id")
                .param("parent", first).param("id", second).update();

        var body = mockMvc.perform(get(context(first.toString())))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        List<String> descendants = JsonPath.read(body, "$.descendants[*].id");
        List<String> ancestors = JsonPath.read(body, "$.ancestors[*].id");
        assertThat(descendants).containsExactly(second.toString());
        assertThat(ancestors).hasSize(40);
    }

    // Home timeline

    @Test
    void homeTimelineHasOwnStatusesAndThoseOfFollowedAccounts() throws Exception {
        var own = create(alice(), "Own");
        var ownDirect = create(alice(), "Own direct", "direct");
        var followedPublic = create(bob(), "Public");
        var followedUnlisted = create(bob(), "Unlisted", "unlisted");
        var followedPrivate = create(bob(), "Private", "private");
        create(bob(), "Direct", "direct");
        create(token("erin", "read write"), "Not followed");
        var remote = remoteAuthor();
        var remotePublic = remoteStatus(remote, Visibility.PUBLIC, null).toString();
        var remotePrivate = remoteStatus(remote, Visibility.PRIVATE, null).toString();
        follow(aliceId(), bobId(), "accepted");
        follow(aliceId(), remote.toString(), "accepted");

        expectIds(withToken(get(HOME), alice()),
                remotePrivate, remotePublic, followedPrivate, followedUnlisted, followedPublic, ownDirect, own);
    }

    @Test
    void homeTimelineLeavesOutPendingFollowsAndSuspendedAccounts() throws Exception {
        create(bob(), "Pending");
        var frank = token("frank", "read write");
        create(frank, "Suspended");
        follow(aliceId(), bobId(), "pending");
        follow(aliceId(), actorId("frank"), "accepted");
        jdbc.sql("UPDATE actor SET suspended_at = now() WHERE username = 'frank'").update();
        try {
            expectIds(withToken(get(HOME), alice()));
        } finally {
            jdbc.sql("UPDATE actor SET suspended_at = NULL WHERE username = 'frank'").update();
        }
    }

    @Test
    void homeTimelineOnlyHasRepliesToSomeoneFollowed() throws Exception {
        var grace = token("grace", "read write");
        var aliceStatus = create(alice(), "Alice");
        var bobStatus = create(bob(), "Bob");
        var graceStatus = create(grace, "Grace");
        follow(aliceId(), bobId(), "accepted");
        var toSelf = create(bob(), "To self", "public", bobStatus);
        var toViewer = create(bob(), "To alice", "public", aliceStatus);
        var toGrace = create(bob(), "To grace", "public", graceStatus);
        var remote = remoteAuthor();
        follow(aliceId(), remote.toString(), "accepted");
        remoteStatus(remote, Visibility.PUBLIC, URI.create("https://elsewhere.test/notes/1"));

        expectIds(withToken(get(HOME), alice()), toViewer, toSelf, bobStatus, aliceStatus);

        follow(aliceId(), actorId("grace"), "accepted");
        expectIds(withToken(get(HOME), alice()), toGrace, toViewer, toSelf, graceStatus, bobStatus, aliceStatus);
    }

    @Test
    void homeTimelineHasAllOfTheViewersOwnReplies() throws Exception {
        var stranger = create(token("heidi", "read write"), "Not followed");
        var reply = create(alice(), "Reply to a stranger", "public", stranger);

        expectIds(withToken(get(HOME), alice()), reply);
    }

    @Test
    void homeTimelineHandlesManyFollows() throws Exception {
        var bobStatus = create(bob(), "Bob");
        var bob = UUID.fromString(bobId());
        var followed = new ArrayList<UUID>(Stream.generate(UUID::randomUUID).limit(40_000).toList());
        followed.add(bob);

        assertThat(timelines.findHome(UUID.fromString(aliceId()), followed, new IdPage(20, null, null, null)))
                .containsExactly(UUID.fromString(bobStatus));
    }

    /**
     * The author's own direct statuses are in both timelines, so the same statuses page through each.
     */
    @ParameterizedTest
    @ValueSource(strings = {HOME, DIRECT})
    void homeAndDirectTimelinesPageAndLink(String timeline) throws Exception {
        var first = create(alice(), "@bob 1", "direct");
        var second = create(alice(), "@bob 2", "direct");
        var third = create(alice(), "@bob 3", "direct");

        expectIds(withToken(get(timeline), alice()).param("limit", "2"), third, second);
        expectIds(withToken(get(timeline), alice()).param("max_id", second), first);
        expectIds(withToken(get(timeline), alice()).param("min_id", first).param("limit", "1"), second);
        mockMvc.perform(withToken(get(timeline), alice()).param("limit", "2"))
                .andExpect(header().string("Link", containsString(timeline + "?limit=2&max_id=" + second)));
    }

    @ParameterizedTest
    @ValueSource(strings = {HOME, DIRECT})
    void homeAndDirectTimelinesNeedAUser(String timeline) throws Exception {
        mockMvc.perform(get(timeline)).andExpect(status().isUnauthorized());
        mockMvc.perform(withToken(get(timeline), appToken()))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error").value("This method requires an authenticated user"));
    }

    // Direct timeline

    @Test
    void directTimelineHasOwnAndAddressedDirectStatusesFromAnyone() throws Exception {
        var own = create(alice(), "@bob psst", "direct");
        var toAlice = create(bob(), "@alice hi", "direct");
        create(bob(), "@carol not for alice", "direct");
        create(bob(), "@alice followers only", "private");
        create(alice(), "Public");

        expectIds(withToken(get(DIRECT), alice()), toAlice, own);
    }

    @Test
    void directTimelineLeavesOutBlockedAuthors() throws Exception {
        create(bob(), "@alice hi", "direct");
        mockMvc.perform(withToken(post("/api/v1/accounts/" + bobId() + "/block"), alice()))
                .andExpect(status().isOk());
        try {
            expectIds(withToken(get(DIRECT), alice()));
        } finally {
            mockMvc.perform(withToken(post("/api/v1/accounts/" + bobId() + "/unblock"), alice()))
                    .andExpect(status().isOk());
        }
    }

    @Test
    void accountStatusesRespectTheViewer() throws Exception {
        create(alice(), "Public");
        create(alice(), "Unlisted", "unlisted");
        create(alice(), "Private", "private");
        create(alice(), "Direct", "direct");
        var path = "/api/v1/accounts/" + aliceId() + "/statuses";

        mockMvc.perform(get(path)).andExpect(jsonPath("$", hasSize(2)));
        mockMvc.perform(withToken(get(path), bob())).andExpect(jsonPath("$", hasSize(2)));
        mockMvc.perform(withToken(get(path), alice())).andExpect(jsonPath("$", hasSize(4)));
        mockMvc.perform(get(path).param("pinned", "true")).andExpect(jsonPath("$", empty()));
        mockMvc.perform(get(path).param("tagged", "x")).andExpect(jsonPath("$", empty()));
    }

    @Test
    void paginatesNewestFirst() throws Exception {
        var first = create(alice(), "1");
        var second = create(alice(), "2");
        var third = create(alice(), "3");
        var fourth = create(alice(), "4");

        expectIds(get(TIMELINE), fourth, third, second, first);
        expectIds(get(TIMELINE).param("limit", "2"), fourth, third);
        expectIds(get(TIMELINE).param("max_id", third), second, first);
        expectIds(get(TIMELINE).param("since_id", second), fourth, third);
        expectIds(get(TIMELINE).param("since_id", first).param("limit", "2"), fourth, third);
        // min_id returns the statuses closest to it, but still newest first.
        expectIds(get(TIMELINE).param("min_id", first).param("limit", "2"), third, second);
        expectIds(get(TIMELINE).param("min_id", first).param("since_id", third).param("limit", "1"), second);
    }

    @Test
    void clampsTheLimitAndRejectsMalformedValues() throws Exception {
        for (var i = 0; i < 41; i++) {
            jdbc.sql("""
                            INSERT INTO status (id, uri, actor_id, text, content, visibility, published_at)
                            VALUES (:id, :uri, :actorId, 'x', '<p>x</p>', 'public', now())
                            """)
                    .param("id", UUID.randomUUID())
                    .param("uri", "https://elysium.example/" + UUID.randomUUID())
                    .param("actorId", UUID.fromString(aliceId()))
                    .update();
        }
        mockMvc.perform(get(TIMELINE)).andExpect(jsonPath("$", hasSize(20)));
        mockMvc.perform(get(TIMELINE).param("limit", "1000")).andExpect(jsonPath("$", hasSize(40)));
        mockMvc.perform(get(TIMELINE).param("limit", "0")).andExpect(jsonPath("$", hasSize(1)));

        mockMvc.perform(get(TIMELINE).param("limit", "many")).andExpect(status().isUnprocessableContent());
        for (var cursor : List.of("max_id", "since_id", "min_id")) {
            mockMvc.perform(get(TIMELINE).param(cursor, "nope"))
                    .andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.error").value(containsString(cursor)));
        }
    }

    @Test
    void linksToTheNeighbouringPages() throws Exception {
        create(alice(), "1");
        var second = create(alice(), "2");
        var third = create(alice(), "3");

        mockMvc.perform(get(TIMELINE).param("limit", "2").param("local", "true").param("ignored", "x"))
                .andExpect(header().string("Link",
                        "<https://elysium.example/api/v1/timelines/public?limit=2&local=true&max_id=%s>; rel=\"next\", "
                                .formatted(second)
                                + "<https://elysium.example/api/v1/timelines/public?limit=2&local=true&min_id=%s>; rel=\"prev\""
                                .formatted(third)));

        // akkoma-fe needs both links even on a page that isn't full. An empty page has nothing to link from.
        mockMvc.perform(get(TIMELINE).param("since_id", second))
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(header().string("Link", containsString("max_id=" + third + ">; rel=\"next\"")))
                .andExpect(header().string("Link", containsString("rel=\"prev\"")));
        mockMvc.perform(get(TIMELINE).param("min_id", third)).andExpect(header().doesNotExist("Link"));

        mockMvc.perform(get("/api/v1/accounts/" + aliceId() + "/statuses").param("exclude_replies", "true"))
                .andExpect(header().string("Link", containsString(
                        "/api/v1/accounts/" + aliceId() + "/statuses?limit=20&exclude_replies=true&min_id=" + third)));
    }

    @Test
    void anIdempotencyKeyPostsOnlyOnceForEachUser() throws Exception {
        var key = UUID.randomUUID().toString();
        var first = expectCreated(createRequest(alice(), "Hello").header("Idempotency-Key", key));
        // A retry isn't checked against the first request, as on Mastodon, so an empty one still gets the status.
        mockMvc.perform(createRequest(alice(), "").header("Idempotency-Key", key))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(first))
                .andExpect(jsonPath("$.content").value("<p>Hello</p>"));
        mockMvc.perform(jsonCreateRequest(alice(), "{\"status\": \"Hello\"}").header("Idempotency-Key", key))
                .andExpect(jsonPath("$.id").value(first));

        assertThat(expectCreated(createRequest(bob(), "Hello").header("Idempotency-Key", key))).isNotEqualTo(first);
        assertThat(expectCreated(createRequest(alice(), "Hello").header("Idempotency-Key", key + "-2")))
                .isNotEqualTo(first);
        // An empty key is no key, so that it doesn't make every status after the first a retry.
        var empty = expectCreated(createRequest(alice(), "Hello").header("Idempotency-Key", ""));
        assertThat(expectCreated(createRequest(alice(), "Hello").header("Idempotency-Key", ""))).isNotEqualTo(empty);
        assertThat(jdbc.sql("SELECT count(*) FROM status").query(Long.class).single()).isEqualTo(5);
    }

    @Test
    void aRequestThatFailsDoesNotUseUpItsIdempotencyKey() throws Exception {
        var key = UUID.randomUUID().toString();
        mockMvc.perform(createRequest(alice(), "").header("Idempotency-Key", key))
                .andExpect(status().isUnprocessableContent());
        mockMvc.perform(createRequest(alice(), "Hello").header("Idempotency-Key", key))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").value("<p>Hello</p>"));
    }

    @Test
    void concurrentRequestsWithAnIdempotencyKeyPostOnce() throws Exception {
        var token = alice();
        var key = UUID.randomUUID().toString();
        var ids = new ArrayList<String>();
        try (var executor = Executors.newFixedThreadPool(8)) {
            List<Callable<String>> creates = IntStream.range(0, 8)
                    .<Callable<String>>mapToObj(i -> () ->
                            expectCreated(createRequest(token, "Hello").header("Idempotency-Key", key)))
                    .toList();
            for (var created : executor.invokeAll(creates)) {
                ids.add(created.get());
            }
        }
        assertThat(ids).hasSize(8).containsOnly(ids.getFirst());
        assertThat(jdbc.sql("SELECT count(*) FROM status").query(Long.class).single()).isEqualTo(1);
    }

    @Test
    void anIdempotencyKeyForADeletedStatusGets404UntilItExpires() throws Exception {
        var key = UUID.randomUUID().toString();
        var first = expectCreated(createRequest(alice(), "Hello").header("Idempotency-Key", key));
        mockMvc.perform(withToken(delete("/api/v1/statuses/" + first), alice())).andExpect(status().isOk());
        mockMvc.perform(createRequest(alice(), "Hello").header("Idempotency-Key", key))
                .andExpect(status().isNotFound());

        jdbc.sql("UPDATE idempotency_key SET created_at = now() - interval '61 minutes'").update();
        assertThat(expectCreated(createRequest(alice(), "Hello").header("Idempotency-Key", key))).isNotEqualTo(first);
    }

    // Previews

    @Test
    void aPreviewIsShownButNotPosted() throws Exception {
        bob();
        mockMvc.perform(createRequest(alice(), "Hello @bob #cats").param("preview", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").isString())
                .andExpect(jsonPath("$.content").value(containsString("<p>Hello ")))
                .andExpect(jsonPath("$.account.username").value("alice"))
                .andExpect(jsonPath("$.mentions[0].username").value("bob"))
                .andExpect(jsonPath("$.tags[0].name").value("cats"))
                .andExpect(jsonPath("$.pleroma.conversation_id").value(nullValue()));
        mockMvc.perform(jsonCreateRequest(alice(), "{\"status\": \"Hello\", \"preview\": true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").value("<p>Hello</p>"));

        expectNoStatuses();
        assertThat(events.stream(StatusStored.class)).isEmpty();
        assertThat(events.stream(StatusPublished.class)).isEmpty();

        expectCreated(createRequest(alice(), "Hello").param("preview", "false"));
        assertThat(jdbc.sql("SELECT count(*) FROM status").query(Long.class).single()).isEqualTo(1);
    }

    @Test
    void aPreviewLooksLikeTheStatusItWouldPost() throws Exception {
        bob();
        var zebra = emojis.addLocal("zebra" + System.nanoTime(), TestImages.png(64, 64), null).shortcode();
        var ant = emojis.addLocal("ant" + System.nanoTime(), TestImages.png(64, 64), null).shortcode();
        var parent = create(bob(), "Parent");
        var text = "**Hi** @bob and @alice #zoo #cats :%s: :%s:".formatted(zebra, ant);
        var previewed = withoutIds(createRequest(alice(), text).param("preview", "true")
                .param("content_type", "text/markdown").param("spoiler_text", "Careful").param("language", "en")
                .param("in_reply_to_id", parent).param("visibility", "unlisted"));
        mockMvc.perform(get("/api/v1/statuses/" + parent)).andExpect(jsonPath("$.replies_count").value(0));
        var posted = withoutIds(createRequest(alice(), text)
                .param("content_type", "text/markdown").param("spoiler_text", "Careful").param("language", "en")
                .param("in_reply_to_id", parent).param("visibility", "unlisted"));

        assertThat(previewed).isEqualTo(posted).containsEntry("in_reply_to_id", parent);
    }

    private Map<String, Object> withoutIds(MockHttpServletRequestBuilder request) throws Exception {
        var body = mockMvc.perform(request).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        var status = new HashMap<>(JsonPath.<Map<String, Object>>read(body, "$"));
        // The account counts its statuses, and only a stored status is in a thread.
        status.keySet().removeAll(List.of("id", "uri", "url", "created_at", "account", "pleroma"));
        return status;
    }

    @Test
    void aPreviewIgnoresIdempotencyKeys() throws Exception {
        var key = UUID.randomUUID().toString();
        mockMvc.perform(createRequest(alice(), "Draft").param("preview", "true").header("Idempotency-Key", key))
                .andExpect(status().isOk());
        var posted = expectCreated(createRequest(alice(), "Hello").header("Idempotency-Key", key));
        mockMvc.perform(get("/api/v1/statuses/" + posted)).andExpect(jsonPath("$.content").value("<p>Hello</p>"));

        mockMvc.perform(createRequest(alice(), "Draft").param("preview", "true").header("Idempotency-Key", key))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(not(equalTo(posted))))
                .andExpect(jsonPath("$.content").value("<p>Draft</p>"));
    }

    @Test
    void aPreviewGetsTheSameErrorsAsPosting() throws Exception {
        var hidden = create(bob(), "Secret", "direct");
        mockMvc.perform(createRequest(alice(), "Reply").param("preview", "true").param("in_reply_to_id", hidden))
                .andExpect(status().isNotFound());
        for (var text : List.of(" ", "a".repeat(5001))) {
            mockMvc.perform(createRequest(alice(), text).param("preview", "true"))
                    .andExpect(status().isUnprocessableContent());
        }
    }

    private void expectNoStatuses() {
        assertThat(jdbc.sql("SELECT count(*) FROM status").query(Long.class).single()).isZero();
    }

    @Test
    void browsersCanReadLinkAndSendIdempotencyKey() throws Exception {
        create(alice(), "Hello");
        mockMvc.perform(get(TIMELINE).header("Origin", "https://app.example"))
                .andExpect(header().string("Access-Control-Allow-Origin", "*"))
                .andExpect(header().string("Access-Control-Expose-Headers", containsString("Link")));
        mockMvc.perform(options("/api/v1/statuses")
                        .header("Origin", "https://app.example")
                        .header("Access-Control-Request-Method", "POST")
                        .header("Access-Control-Request-Headers", "Authorization, Idempotency-Key"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Headers", containsString("Idempotency-Key")));
    }

    // Accounts and the instance

    @Test
    void statusStatsLeaveOutDirectAndRemoteStatusesAndFollowDeletions() throws Exception {
        var first = create(alice(), "First");
        jdbc.sql("UPDATE status SET published_at = '2020-01-02T00:00:00Z' WHERE id = :id::uuid").param("id", first).update();
        var second = create(alice(), "Second");
        create(alice(), "Direct", "direct");
        create(bob(), "Other account");
        remote(Visibility.PUBLIC);
        expectStatusStats(3, 2, not(nullValue()));
        mockMvc.perform(withToken(get(VERIFY_CREDENTIALS), alice()))
                .andExpect(jsonPath("$.username").value("alice"))
                .andExpect(jsonPath("$.source.privacy").value("public"))
                .andExpect(jsonPath("$.account").doesNotExist())
                .andExpect(jsonPath("$.last_status_at").value(matchesPattern("\\d{4}-\\d{2}-\\d{2}")));

        mockMvc.perform(withToken(delete("/api/v1/statuses/" + second), alice())).andExpect(status().isOk());
        expectStatusStats(2, 1, equalTo("2020-01-02"));

        mockMvc.perform(withToken(delete("/api/v1/statuses/" + first), alice())).andExpect(status().isOk());
        expectStatusStats(1, 0, nullValue());
    }

    @Test
    void deletingAnAccountRemovesItsStatusesFromTheInstanceCount() throws Exception {
        create(bob(), "Kept");
        var erin = token("erin", "read write");
        create(erin, "One");
        create(erin, "Two");
        mockMvc.perform(get("/api/v1/instance")).andExpect(jsonPath("$.stats.status_count").value(3));

        jdbc.sql("DELETE FROM actor WHERE username = 'erin'").update();
        mockMvc.perform(get("/api/v1/instance")).andExpect(jsonPath("$.stats.status_count").value(1));
    }

    @Test
    void ignoresATrailingSlashOnApiPaths() throws Exception {
        mockMvc.perform(get("/api/v1/instance/"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.uri").value("elysium.example"));
        mockMvc.perform(get("/api/v2/instance/"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.domain").value("elysium.example"));
        mockMvc.perform(get("/api/v1/accounts/verify_credentials/")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/accounts/verify_credentials/").header("Authorization", "Bearer " + alice()))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/apps/")
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("client_name", "Trailing slash app")
                        .param("redirect_uris", "urn:ietf:wg:oauth:2.0:oob"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.client_id").isNotEmpty());
    }

    @Test
    void instanceAdvertisesTheLengthLimitWithoutAToken() throws Exception {
        alice();
        create(alice(), "Public");
        create(alice(), "Direct", "direct");
        mockMvc.perform(get("/api/v1/instance"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.uri").value("elysium.example"))
                .andExpect(jsonPath("$.title").value("elysium.example"))
                .andExpect(jsonPath("$.version").value("4.1.0 (compatible; Elysium)"))
                .andExpect(jsonPath("$.urls.streaming_api").value("wss://elysium.example"))
                .andExpect(jsonPath("$.max_toot_chars").value(5000))
                .andExpect(jsonPath("$.configuration.statuses.max_characters").value(5000))
                .andExpect(jsonPath("$.configuration.statuses.max_media_attachments").value(4))
                .andExpect(jsonPath("$.configuration.statuses.characters_reserved_per_url").value(23))
                .andExpect(jsonPath("$.configuration.statuses.supported_mime_types")
                        .value(contains("text/plain", "text/markdown")))
                .andExpect(jsonPath("$.configuration.media_attachments.supported_mime_types", not(empty())))
                .andExpect(jsonPath("$.configuration.polls.max_options").value(4))
                .andExpect(jsonPath("$.configuration.accounts.max_featured_tags").value(10))
                .andExpect(jsonPath("$.stats.status_count").value(1))
                .andExpect(jsonPath("$.registrations").value(false))
                .andExpect(jsonPath("$.contact_account").value(nullValue()))
                .andExpect(jsonPath("$.rules", empty()));
    }

    // Helpers

    private String alice() throws Exception {
        return token("alice", "read write");
    }

    private String bob() throws Exception {
        return token("bob", "read write");
    }

    private String carol() throws Exception {
        return token("carol", "read write");
    }

    private String aliceId() throws Exception {
        return actorId("alice");
    }

    private String bobId() throws Exception {
        return actorId("bob");
    }

    private void expectStatusStats(int instanceCount, int aliceCount, Matcher<Object> aliceLastStatusAt) throws Exception {
        mockMvc.perform(get("/api/v1/instance")).andExpect(jsonPath("$.stats.status_count").value(instanceCount));
        mockMvc.perform(withToken(get(VERIFY_CREDENTIALS), alice()))
                .andExpect(jsonPath("$.statuses_count").value(aliceCount))
                .andExpect(jsonPath("$.last_status_at").value(aliceLastStatusAt));
    }

    private String actorId(String username) throws Exception {
        token(username, "read write");
        return jdbc.sql("SELECT id FROM actor WHERE username = :username")
                .param("username", username)
                .query(String.class)
                .single();
    }

    private UUID remoteAuthor() {
        var host = "h" + UUID.randomUUID() + ".test";
        var uri = URI.create("https://" + host + "/users/s");
        return actors.upsertRemote(
                new RemoteActorProfile(uri, "s", host, URI.create(uri + "/inbox"), null, null, null, null)).id();
    }

    private UUID remoteStatus(UUID authorId, Visibility visibility, @Nullable URI inReplyTo) {
        var author = actors.findById(authorId).orElseThrow();
        return remoteStatuses.storeRemote(new RemoteStatus(
                URI.create(author.uri() + "/notes/" + UUID.randomUUID()), null, authorId, "<p>Hi</p>", null, null,
                visibility, false, inReplyTo, Instant.now())).orElseThrow();
    }

    private void follow(String followerId, String followedId, String state) {
        jdbc.sql("""
                        INSERT INTO follow (id, follower_id, followed_id, state, activity_uri)
                        VALUES (:id, :follower, :followed, :state, :activity)
                        """)
                .param("id", UUID.randomUUID())
                .param("follower", UUID.fromString(followerId))
                .param("followed", UUID.fromString(followedId))
                .param("state", state)
                .param("activity", "https://elysium.example/follows/" + UUID.randomUUID())
                .update();
    }

    /**
     * Stores a status from a new actor on another server.
     */
    private UUID remote(Visibility visibility) {
        var host = "h" + UUID.randomUUID() + ".test";
        var uri = URI.create("https://" + host + "/users/s");
        var author = actors.upsertRemote(
                new RemoteActorProfile(uri, "s", host, URI.create(uri + "/inbox"), null, null, null, null));
        return remoteStatuses.storeRemote(new RemoteStatus(
                URI.create("https://" + host + "/notes/" + UUID.randomUUID()),
                URI.create("https://" + host + "/@s/1"),
                author.id(),
                "<p>From afar</p>",
                null,
                null,
                visibility,
                false,
                null,
                Instant.now())).orElseThrow();
    }

    private String create(String token, String text) throws Exception {
        return create(token, text, "public");
    }

    private String create(String token, String text, String visibility) throws Exception {
        return expectCreated(createRequest(token, text).param("visibility", visibility));
    }

    private String create(String token, String text, String visibility, String parent) throws Exception {
        return expectCreated(createRequest(token, text).param("visibility", visibility).param("in_reply_to_id", parent));
    }

    private String expectCreated(MockHttpServletRequestBuilder request) throws Exception {
        var body = mockMvc.perform(request)
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.id");
    }

    private MockHttpServletRequestBuilder createRequest(String token, String text) {
        return withToken(post("/api/v1/statuses"), token)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .param("status", text);
    }

    private MockHttpServletRequestBuilder jsonCreateRequest(String token, String body) {
        return withToken(post("/api/v1/statuses"), token).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private int conversationId(String id) throws Exception {
        var body = mockMvc.perform(get("/api/v1/statuses/" + id)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.<Integer>read(body, "$.pleroma.conversation_id");
    }

    private static String context(String id) {
        return "/api/v1/statuses/" + id + "/context";
    }

    private void expectContext(MockHttpServletRequestBuilder request, List<String> ancestors, List<String> descendants)
            throws Exception {
        var body = mockMvc.perform(request).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        List<String> foundAncestors = JsonPath.read(body, "$.ancestors[*].id");
        List<String> foundDescendants = JsonPath.read(body, "$.descendants[*].id");
        assertThat(foundAncestors).containsExactlyElementsOf(ancestors);
        assertThat(foundDescendants).containsExactlyElementsOf(descendants);
    }

    private void expectIds(MockHttpServletRequestBuilder request, String... ids) throws Exception {
        var body = mockMvc.perform(request).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        List<String> found = JsonPath.read(body, "$[*].id");
        assertThat(found).containsExactly(ids);
    }

    private static MockHttpServletRequestBuilder withToken(MockHttpServletRequestBuilder request, String token) {
        return request.header("Authorization", "Bearer " + token);
    }

    private String token(String username, String scope) throws Exception {
        var cached = TOKENS.get(username + " " + scope);
        if (cached != null) {
            return cached;
        }
        if (TOKENS.keySet().stream().noneMatch(key -> key.startsWith(username + " "))) {
            mockMvc.perform(post("/signup").with(csrf())
                            .param("invite", TestAccounts.invite(jdbc))
                            .param("username", username)
                            .param("password", PASSWORD)
                            .param("confirmPassword", PASSWORD))
                    .andExpect(status().is3xxRedirection());
        }

        var token = TestOAuth.userToken(mockMvc, username, PASSWORD, scope);
        TOKENS.put(username + " " + scope, token);
        return token;
    }

    private String appToken() throws Exception {
        var cached = TOKENS.get("app");
        if (cached != null) {
            return cached;
        }
        var app = TestOAuth.registerApp(mockMvc, "read write");
        var token = accessToken(post("/oauth/token")
                .param("grant_type", "client_credentials")
                .param("scope", "read write")
                .param("client_id", requireNonNull(app.get("client_id")))
                .param("client_secret", requireNonNull(app.get("client_secret"))));
        TOKENS.put("app", token);
        return token;
    }

    private String accessToken(MockHttpServletRequestBuilder request) throws Exception {
        var body = mockMvc.perform(request)
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.access_token");
    }

    /**
     * Stubs the spy while the context starts, before jobs and listeners can call it. Stubbing it during a test races
     * with their threads, since Mockito keeps a stubbing in progress on the mock rather than per thread, and a call from
     * another thread then takes the stub's answer.
     */
    @TestConfiguration
    static class HiddenAuthors {

        /**
         * Whose actor {@link ActorService#findByIds} leaves out, or null for nobody.
         */
        static volatile @Nullable String username;

        @Bean
        SmartInitializingSingleton hideAuthors(ActorService actors) {
            return () -> doAnswer(invocation -> {
                var found = (List<?>) invocation.callRealMethod();
                var hidden = username;
                return hidden == null ? found : found.stream()
                        .filter(actor -> !((Actor) actor).username().equals(hidden))
                        .toList();
            }).when(actors).findByIds(any());
        }
    }
}
