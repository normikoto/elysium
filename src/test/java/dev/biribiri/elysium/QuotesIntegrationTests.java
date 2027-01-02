package dev.biribiri.elysium;

import com.jayway.jsonpath.JsonPath;
import dev.biribiri.elysium.actor.Actor;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.actor.RemoteActorProfile;
import dev.biribiri.elysium.actor.RemoteActorResolver;
import dev.biribiri.elysium.content.QuoteApproval;
import dev.biribiri.elysium.content.QuoteDecision;
import dev.biribiri.elysium.content.QuoteService;
import dev.biribiri.elysium.content.QuoteState;
import dev.biribiri.elysium.content.RemoteQuote;
import dev.biribiri.elysium.content.RemoteStatus;
import dev.biribiri.elysium.content.RemoteStatuses;
import dev.biribiri.elysium.content.Visibility;
import dev.biribiri.elysium.graph.BlockService;
import org.springframework.test.web.servlet.ResultActions;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Quoting statuses through the client API. No job worker runs, so activities are only queued. Quotes from other servers
 * are tested in {@code QuoteIntegrationTests}.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = {
        "elysium.instance.base-url=https://elysium.example",
        "elysium.jobs.worker-enabled=false"
})
@AutoConfigureMockMvc
class QuotesIntegrationTests {

    private static final String PASSWORD = "correct horse battery staple";
    private static final String PUBLIC = "https://www.w3.org/ns/activitystreams#Public";
    private static final Duration WAIT = Duration.ofSeconds(30);
    private static final Map<String, String> TOKENS = new HashMap<>();

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcClient jdbc;
    @Autowired
    private ActorService actors;
    @Autowired
    private RemoteStatuses remoteStatuses;
    @Autowired
    private QuoteService quotes;
    @Autowired
    private BlockService blocks;
    @MockitoBean
    private RemoteActorResolver resolver;

    @BeforeEach
    void setUp() {
        TestAccounts.makeSureAnAccountExists(actors);
        jdbc.sql("DELETE FROM follow").update();
        jdbc.sql("DELETE FROM account_block").update();
        jdbc.sql("DELETE FROM account_mute").update();
        jdbc.sql("DELETE FROM posting_default").update();
    }

    @Test
    void aQuoteOfALocalStatusIsAcceptedNotifiesItsAuthorAndLastsUntilAnEditRemovesIt() throws Exception {
        account("qalice");
        var bob = account("qbob");
        var quoted = createStatus("qbob", Map.of("status", "original"));
        var quote = createStatus("qalice", Map.of("status", "look at this", "quoted_status_id", quoted));

        mockMvc.perform(withToken(get("/api/v1/statuses/" + quote), token("qalice")))
                .andExpect(jsonPath("$.quote.state").value("accepted"))
                .andExpect(jsonPath("$.quote.quoted_status.id").value(quoted))
                .andExpect(jsonPath("$.quote.quoted_status.quote").doesNotExist())
                .andExpect(jsonPath("$.content", startsWith("<p class=\"quote-inline\">RE: <a href=\"https://elysium.example/users/qbob/statuses/" + quoted)))
                .andExpect(jsonPath("$.content", containsString("<p>look at this</p>")));
        mockMvc.perform(withToken(get("/api/v1/statuses/" + quoted), token("qbob")))
                .andExpect(jsonPath("$.quotes_count").value(1))
                .andExpect(jsonPath("$.pleroma.quotes_count").value(1))
                .andExpect(jsonPath("$.quote_approval.automatic[0]").value("public"))
                .andExpect(jsonPath("$.quote_approval.current_user").value("automatic"));
        await().atMost(WAIT).untilAsserted(() -> mockMvc.perform(
                        withToken(get("/api/v1/notifications").param("types[]", "quote"), token("qbob")))
                .andExpect(jsonPath("$[0].type").value("quote"))
                .andExpect(jsonPath("$[0].status.id").value(quote)));
        assertThat(jdbc.sql("SELECT silent FROM status_mention WHERE status_id = :id AND actor_id = :bob")
                .param("id", UUID.fromString(quote)).param("bob", bob.id()).query(Boolean.class).single()).isTrue();

        edit("qalice", quote, Map.of("status", "edited"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", startsWith("<p class=\"quote-inline\">")))
                .andExpect(jsonPath("$.quote.state").value("accepted"));
        edit("qalice", quote, Map.of("status", "edited again", "quoted_status_id", quoted))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", startsWith("<p class=\"quote-inline\">")))
                .andExpect(jsonPath("$.quote.state").value("accepted"))
                .andExpect(jsonPath("$.quote.quoted_status.id").value(quoted));

        edit("qalice", quote, Map.of("status", "no longer quoting", "quoted_status_id", ""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").value("<p>no longer quoting</p>"))
                .andExpect(jsonPath("$.quote").isEmpty());
        mockMvc.perform(withToken(get("/api/v1/statuses/" + quoted), token("qbob")))
                .andExpect(jsonPath("$.quotes_count").value(0));
        await().atMost(WAIT).untilAsserted(() -> mockMvc.perform(
                        withToken(get("/api/v1/notifications").param("types[]", "quote"), token("qbob")))
                .andExpect(jsonPath("$[?(@.status.id == '" + quote + "')]").isEmpty()));

        var again = createStatus("qalice", Map.of("status", "quoting", "quoted_status_id", quoted));
        mockMvc.perform(withToken(put("/api/v1/statuses/" + again), token("qalice"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\": \"no longer quoting\", \"quoted_status_id\": null}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.quote").isEmpty());
    }

    @Test
    void aTextThatLinksTheQuotedStatusHasNoFallback() throws Exception {
        account("qbob");
        var quoted = createStatus("qbob", Map.of("status", "original"));
        var link = "https://elysium.example/users/qbob/statuses/" + quoted;
        var quote = createStatus("qalice", Map.of("status", "see " + link, "quoted_status_id", quoted));

        mockMvc.perform(withToken(get("/api/v1/statuses/" + quote), token("qalice")))
                .andExpect(jsonPath("$.content", startsWith("<p>see ")));
    }

    @Test
    void theAuthorsPolicyDecidesWhoCanQuote() throws Exception {
        var bob = account("qbob");
        var nobody = createStatus("qbob", Map.of("status", "mine", "quote_approval_policy", "nobody"));
        var followers = createStatus("qbob", Map.of("status", "theirs", "quote_approval_policy", "followers"));

        quote("qalice", nobody).andExpect(status().isUnprocessableContent());
        quote("qalice", followers).andExpect(status().isUnprocessableContent());
        mockMvc.perform(withToken(get("/api/v1/statuses/" + nobody), token("qalice")))
                .andExpect(jsonPath("$.quote_approval.automatic").isEmpty())
                .andExpect(jsonPath("$.quote_approval.current_user").value("denied"));
        mockMvc.perform(withToken(post("/api/v1/accounts/" + bob.id() + "/follow"), token("qalice")))
                .andExpect(status().isOk());
        quote("qalice", followers).andExpect(status().isOk());
        quote("qbob", nobody).andExpect(status().isOk());
        quote("qalice", UUID.randomUUID().toString()).andExpect(status().isNotFound());
    }

    @Test
    void theAccountsDefaultAppliesAndCanBeChanged() throws Exception {
        mockMvc.perform(withToken(patch("/api/v1/accounts/update_credentials"), token("qbob"))
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("source[quote_policy]", "followers"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source.quote_policy").value("followers"));
        var id = createStatus("qbob", Map.of("status", "by default"));
        mockMvc.perform(withToken(get("/api/v1/statuses/" + id), token("qbob")))
                .andExpect(jsonPath("$.quote_approval.automatic[0]").value("followers"));
        mockMvc.perform(withToken(patch("/api/v1/accounts/update_credentials"), token("qbob"))
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("source[quote_policy]", "everyone"))
                .andExpect(status().isUnprocessableContent());

        mockMvc.perform(withToken(put("/api/v1/statuses/" + id + "/interaction_policy"), token("qbob"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"quote_approval_policy\":\"public\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.quote_approval.automatic[0]").value("public"));
        mockMvc.perform(withToken(put("/api/v1/statuses/" + id + "/interaction_policy"), token("qalice"))
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("quote_approval_policy", "nobody"))
                .andExpect(status().isNotFound());
    }

    @Test
    void aFollowersOnlyStatusCanOnlyBeQuotedByItsAuthorWhichKeepsTheQuoteFollowersOnly() throws Exception {
        var bob = account("qbob");
        mockMvc.perform(withToken(post("/api/v1/accounts/" + bob.id() + "/follow"), token("qalice")))
                .andExpect(status().isOk());
        var privately = createStatus("qbob", Map.of("status", "between us", "visibility", "private"));

        quote("qalice", privately).andExpect(status().isUnprocessableContent());
        quote("qbob", privately).andExpect(status().isOk())
                .andExpect(jsonPath("$.visibility").value("private"))
                .andExpect(jsonPath("$.quote.state").value("accepted"))
                .andExpect(jsonPath("$.quote_approval.automatic").isEmpty());
    }

    @Test
    void revokingAQuoteHidesWhatItQuotes() throws Exception {
        account("qbob");
        var quoted = createStatus("qbob", Map.of("status", "original"));
        var quote = createStatus("qalice", Map.of("status", "quoting", "quoted_status_id", quoted));
        var other = createStatus("qalice", Map.of("status", "not a quote"));

        revoke("qalice", quoted, quote).andExpect(status().isForbidden());
        revoke("qbob", quoted, other).andExpect(status().isNotFound());
        revoke("qbob", quoted, quote).andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(quote))
                .andExpect(jsonPath("$.quote.state").value("revoked"))
                .andExpect(jsonPath("$.quote.quoted_status").isEmpty());
        revoke("qbob", quoted, quote).andExpect(status().isOk());
        mockMvc.perform(withToken(get("/api/v1/statuses/" + quoted), token("qbob")))
                .andExpect(jsonPath("$.quotes_count").value(0));
    }

    @Test
    void listsAStatusesAcceptedQuotesNewestFirst() throws Exception {
        account("qbob");
        var quoted = createStatus("qbob", Map.of("status", "original"));
        var first = createStatus("qalice", Map.of("status", "one", "quoted_status_id", quoted));
        var second = createStatus("qalice", Map.of("status", "two", "quoted_status_id", quoted));
        var revoked = createStatus("qalice", Map.of("status", "three", "quoted_status_id", quoted));
        revoke("qbob", quoted, revoked).andExpect(status().isOk());

        var body = mockMvc.perform(withToken(get("/api/v1/statuses/" + quoted + "/quotes").param("limit", "1"),
                        token("qbob")))
                .andExpect(status().isOk())
                .andExpect(header().string("Link", containsString("max_id=" + second)))
                .andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<List<String>>read(body, "$[*].id")).containsExactly(second);
        body = mockMvc.perform(withToken(get("/api/v1/statuses/" + quoted + "/quotes").param("max_id", second),
                        token("qbob")))
                .andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<List<String>>read(body, "$[*].id")).containsExactly(first);
    }

    @Test
    void pleromasQuoteIdQuotesAStatusFromAFormOrJson() throws Exception {
        account("qalice");
        account("qbob");
        var quoted = createStatus("qbob", Map.of("status", "original"));

        var fromForm = createStatus("qalice", Map.of("status", "from a form", "quote_id", quoted));
        mockMvc.perform(withToken(get("/api/v1/statuses/" + fromForm), token("qalice")))
                .andExpect(jsonPath("$.quote.state").value("accepted"))
                .andExpect(jsonPath("$.quote.quoted_status.id").value(quoted));
        mockMvc.perform(withToken(post("/api/v1/statuses"), token("qalice"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\": \"from JSON\", \"quote_id\": \"" + quoted + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.quote.quoted_status.id").value(quoted));
        var both = createStatus("qalice", Map.of("status", "both", "quote_id", quoted, "quoted_status_id", quoted));
        mockMvc.perform(withToken(get("/api/v1/statuses/" + both), token("qalice")))
                .andExpect(jsonPath("$.quote.quoted_status.id").value(quoted));
    }

    @Test
    void quoteIdAndQuotedStatusIdMustBeTheSameStatus() throws Exception {
        account("qalice");
        account("qbob");
        var quoted = createStatus("qbob", Map.of("status", "original"));
        var other = createStatus("qbob", Map.of("status", "another"));

        mockMvc.perform(withToken(post("/api/v1/statuses"), token("qalice"))
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("status", "which one")
                        .param("quoted_status_id", quoted)
                        .param("quote_id", other))
                .andExpect(status().isUnprocessableContent());
        var boost = JsonPath.<String>read(mockMvc.perform(withToken(post("/api/v1/statuses/" + quoted + "/reblog"),
                        token("qalice")))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(), "$.id");
        var viaBoost = createStatus("qalice", Map.of("status", "the same one", "quoted_status_id", boost,
                "quote_id", quoted));
        mockMvc.perform(withToken(get("/api/v1/statuses/" + viaBoost), token("qalice")))
                .andExpect(jsonPath("$.quote.quoted_status.id").value(quoted));
        mockMvc.perform(withToken(post("/api/v1/statuses"), token("qalice"))
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("status", "nothing to see")
                        .param("quote_id", UUID.randomUUID().toString()))
                .andExpect(status().isNotFound());
    }

    @Test
    void listsQuotesAtPleromasPathToo() throws Exception {
        account("qbob");
        var quoted = createStatus("qbob", Map.of("status", "original"));
        var first = createStatus("qalice", Map.of("status", "one", "quoted_status_id", quoted));
        var second = createStatus("qalice", Map.of("status", "two", "quoted_status_id", quoted));

        var body = mockMvc.perform(withToken(
                        get("/api/v1/pleroma/statuses/" + quoted + "/quotes").param("limit", "1"), token("qbob")))
                .andExpect(status().isOk())
                .andExpect(header().string("Link", containsString(
                        "/api/v1/pleroma/statuses/" + quoted + "/quotes?limit=1&max_id=" + second)))
                .andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<List<String>>read(body, "$[*].id")).containsExactly(second);
        body = mockMvc.perform(withToken(
                        get("/api/v1/pleroma/statuses/" + quoted + "/quotes").param("max_id", second), token("qbob")))
                .andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<List<String>>read(body, "$[*].id")).containsExactly(first);
    }

    @Test
    void showsWhyAQuotedStatusIsHidden() throws Exception {
        var bob = account("qbob");
        var quoted = createStatus("qbob", Map.of("status", "original"));
        var quote = createStatus("qcarol", Map.of("status", "quoting", "quoted_status_id", quoted));

        mockMvc.perform(withToken(post("/api/v1/accounts/" + bob.id() + "/mute"), token("qalice")))
                .andExpect(status().isOk());
        mockMvc.perform(withToken(get("/api/v1/statuses/" + quote), token("qalice")))
                .andExpect(jsonPath("$.quote.state").value("muted_account"))
                .andExpect(jsonPath("$.quote.quoted_status.id").value(quoted));
        mockMvc.perform(withToken(post("/api/v1/accounts/" + bob.id() + "/block"), token("qalice")))
                .andExpect(status().isOk());
        mockMvc.perform(withToken(get("/api/v1/statuses/" + quote), token("qalice")))
                .andExpect(jsonPath("$.quote.state").value("blocked_account"));

        mockMvc.perform(withToken(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete(
                        "/api/v1/statuses/" + quoted), token("qbob")))
                .andExpect(status().isOk());
        mockMvc.perform(withToken(get("/api/v1/statuses/" + quote), token("qcarol")))
                .andExpect(jsonPath("$.quote.state").value("deleted"))
                .andExpect(jsonPath("$.quote.quoted_status").isEmpty());
    }

    @Test
    void anEditCanRemoveAQuoteOfADeletedStatus() throws Exception {
        account("qbob");
        var quoted = createStatus("qbob", Map.of("status", "original"));
        var quote = createStatus("qalice", Map.of("status", "quoting", "quoted_status_id", quoted));
        mockMvc.perform(withToken(delete("/api/v1/statuses/" + quoted), token("qbob"))).andExpect(status().isOk());

        edit("qalice", quote, Map.of("status", "quoting", "quoted_status_id", ""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").value("<p>quoting</p>"))
                .andExpect(jsonPath("$.quote").isEmpty());
    }

    @Test
    void anEditCanQuoteAnotherStatus() throws Exception {
        var bob = account("qbob");
        var carol = account("qcarol");
        var quoted = createStatus("qbob", Map.of("status", "original"));
        var other = createStatus("qcarol", Map.of("status", "another"));
        var reviewed = createStatus("qcarol", Map.of("status", "reviewed", "quote_approval_policy", "nobody",
                "quote_others", "review"));
        var quote = createStatus("qalice", Map.of("status", "quoting", "quoted_status_id", quoted));

        edit("qalice", quote, Map.of("status", "quoting another", "quoted_status_id", other))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", startsWith(
                        "<p class=\"quote-inline\">RE: <a href=\"https://elysium.example/users/qcarol/statuses/" + other)))
                .andExpect(jsonPath("$.quote.state").value("accepted"))
                .andExpect(jsonPath("$.quote.quoted_status.id").value(other));
        assertThat(silentMentions(quote)).contains(bob.id(), carol.id());
        await().atMost(WAIT).untilAsserted(() -> mockMvc.perform(
                        withToken(get("/api/v1/notifications").param("types[]", "quote"), token("qcarol")))
                .andExpect(jsonPath("$[0].status.id").value(quote)));
        await().atMost(WAIT).untilAsserted(() -> mockMvc.perform(
                        withToken(get("/api/v1/notifications").param("types[]", "quote"), token("qbob")))
                .andExpect(jsonPath("$[?(@.status.id == '" + quote + "')]").isEmpty()));

        edit("qalice", quote, Map.of("status", "quoting one to review", "quoted_status_id", reviewed))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.quote.state").value("pending"));
        await().atMost(WAIT).untilAsserted(() -> mockMvc.perform(
                        withToken(get("/api/v1/notifications").param("types[]", "pending.quote"), token("qcarol")))
                .andExpect(jsonPath("$[0].status.id").value(quote)));
        await().atMost(WAIT).untilAsserted(() -> mockMvc.perform(
                        withToken(get("/api/v1/notifications").param("types[]", "quote"), token("qcarol")))
                .andExpect(jsonPath("$[?(@.status.id == '" + quote + "')]").isEmpty()));

        var unquoted = createStatus("qalice", Map.of("status", "nothing yet"));
        edit("qalice", unquoted, Map.of("status", "something now", "quoted_status_id", quoted))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.quote.state").value("accepted"));
        assertThat(silentMentions(unquoted)).containsExactly(bob.id());
    }

    @Test
    void theHistoryShowsAQuoteUntilItsReplacedOrRemoved() throws Exception {
        account("qbob");
        var quoted = createStatus("qbob", Map.of("status", "original"));
        var other = createStatus("qbob", Map.of("status", "another"));
        var id = createStatus("qalice", Map.of("status", "nothing yet"));
        edit("qalice", id, Map.of("status", "quoting", "quoted_status_id", quoted)).andExpect(status().isOk());
        edit("qalice", id, Map.of("status", "still quoting")).andExpect(status().isOk());
        history(id, "qalice")
                .andExpect(jsonPath("$", hasSize(3)))
                .andExpect(jsonPath("$[0].quote").isEmpty())
                .andExpect(jsonPath("$[1].quote.state").value("accepted"))
                .andExpect(jsonPath("$[1].quote.quoted_status.id").value(quoted))
                .andExpect(jsonPath("$[2].quote.state").value("accepted"))
                .andExpect(jsonPath("$[2].quote.quoted_status.id").value(quoted));

        edit("qalice", id, Map.of("status", "quoting another", "quoted_status_id", other)).andExpect(status().isOk());
        history(id, "qalice")
                .andExpect(jsonPath("$[0].quote").isEmpty())
                .andExpect(jsonPath("$[1].quote.state").value("pending"))
                .andExpect(jsonPath("$[1].quote.quoted_status").isEmpty())
                .andExpect(jsonPath("$[2].quote.state").value("pending"))
                .andExpect(jsonPath("$[3].quote.quoted_status.id").value(other));

        edit("qalice", id, Map.of("status", "no longer quoting", "quoted_status_id", "")).andExpect(status().isOk());
        history(id, "qalice")
                .andExpect(jsonPath("$[3].quote.state").value("pending"))
                .andExpect(jsonPath("$[3].quote.quoted_status").isEmpty())
                .andExpect(jsonPath("$[4].quote").isEmpty());
    }

    @Test
    void theHistoryHidesAQuoteAsTheStatusDoes() throws Exception {
        var bob = account("qbob");
        var quoted = createStatus("qbob", Map.of("status", "original"));
        var id = createStatus("qcarol", Map.of("status", "quoting", "quoted_status_id", quoted));
        edit("qcarol", id, Map.of("status", "edited")).andExpect(status().isOk());

        mockMvc.perform(withToken(post("/api/v1/accounts/" + bob.id() + "/mute"), token("qalice")))
                .andExpect(status().isOk());
        history(id, "qalice").andExpect(jsonPath("$[0].quote.state").value("muted_account"));
        mockMvc.perform(get("/api/v1/statuses/" + id + "/history"))
                .andExpect(jsonPath("$[0].quote.state").value("accepted"));

        revoke("qbob", quoted, id).andExpect(status().isOk());
        history(id, "qcarol")
                .andExpect(jsonPath("$[0].quote.state").value("revoked"))
                .andExpect(jsonPath("$[0].quote.quoted_status").isEmpty())
                .andExpect(jsonPath("$[1].quote.state").value("revoked"));
    }

    private ResultActions history(String status, String username) throws Exception {
        return mockMvc.perform(withToken(get("/api/v1/statuses/" + status + "/history"), token(username)))
                .andExpect(status().isOk());
    }

    @Test
    void anEditCantQuoteWhatTheStatusCouldnt() throws Exception {
        account("qbob");
        var quoted = createStatus("qbob", Map.of("status", "original"));
        var closed = createStatus("qbob", Map.of("status", "mine", "quote_approval_policy", "nobody"));
        var ownPrivate = createStatus("qalice", Map.of("status", "for followers", "visibility", "private"));
        var localOnly = createStatus("qbob", Map.of("status", "here only", "local_only", "true"));
        var quote = createStatus("qalice", Map.of("status", "quoting", "quoted_status_id", quoted));

        edit("qalice", quote, Map.of("status", "edited", "quoted_status_id", closed))
                .andExpect(status().isUnprocessableContent());
        edit("qalice", quote, Map.of("status", "edited", "quoted_status_id", UUID.randomUUID().toString()))
                .andExpect(status().isNotFound());
        edit("qalice", quote, Map.of("status", "edited", "quoted_status_id", quote))
                .andExpect(status().isUnprocessableContent());
        edit("qalice", quote, Map.of("status", "edited", "quoted_status_id", ownPrivate))
                .andExpect(status().isUnprocessableContent());
        edit("qalice", quote, Map.of("status", "edited", "quoted_status_id", localOnly))
                .andExpect(status().isUnprocessableContent());
        mockMvc.perform(withToken(get("/api/v1/statuses/" + quote), token("qalice")))
                .andExpect(jsonPath("$.content", containsString("<p>quoting</p>")))
                .andExpect(jsonPath("$.quote.quoted_status.id").value(quoted));

        var remote = remote();
        var remoteStatus = storeRemote(remote, null);
        var hereOnly = createStatus("qalice", Map.of("status", "here", "local_only", "true"));
        edit("qalice", hereOnly, Map.of("status", "edited", "quoted_status_id", remoteStatus.toString()))
                .andExpect(status().isUnprocessableContent());
    }

    @Test
    void anEditThatQuotesARemoteStatusAsksUnderANewRequest() throws Exception {
        var alice = account("qalice");
        account("qbob");
        var remote = remote();
        var remoteStatus = storeRemote(remote, new QuoteApproval(Set.of(QuoteApproval.Audience.PUBLIC), Set.of()));
        var quoted = createStatus("qbob", Map.of("status", "original"));
        var quote = createStatus("qalice", Map.of("status", "quoting", "quoted_status_id", remoteStatus.toString()));
        var quoteUri = "https://elysium.example/users/qalice/statuses/" + quote;
        await().atMost(WAIT).until(() -> bodiesOfType(alice, "QuoteRequest", quote), found -> found.size() == 1);

        edit("qalice", quote, Map.of("status", "quoting bob", "quoted_status_id", quoted))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.quote.state").value("accepted"));
        assertThat(quotes.answerRequest(URI.create(quoteUri + "#quote_request"), remote.uri(),
                URI.create(remote.uri() + "/approvals/1"))).isFalse();

        edit("qalice", quote, Map.of("status", "quoting dave again", "quoted_status_id", remoteStatus.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.quote.state").value("pending"));
        var requests = await().atMost(WAIT).until(() -> bodiesOfType(alice, "QuoteRequest", quote),
                found -> found.size() == 2);
        var ids = requests.stream().map(body -> JsonPath.<String>read(body, "$.id")).toList();
        assertThat(ids).contains(quoteUri + "#quote_request")
                .anyMatch(id -> id.matches(java.util.regex.Pattern.quote(quoteUri + "#quote_request/") + "\\d+"));
        var update = await().atMost(WAIT).until(() -> bodiesOfType(alice, "Update", quote),
                found -> found.stream().anyMatch(body -> body.contains("quoting dave again")));
        var latest = update.stream().filter(body -> body.contains("quoting dave again")).findFirst().orElseThrow();
        assertThat(JsonPath.<String>read(latest, "$.object.quote")).isEqualTo(remote.uri() + "/statuses/1");
        assertThat(JsonPath.<List<String>>read(latest, "$.object.cc")).contains(remote.uri().toString());

        edit("qalice", quote, Map.of("status", "quoting nobody", "quoted_status_id", ""))
                .andExpect(status().isOk());
        var removal = await().atMost(WAIT).until(() -> bodiesOfType(alice, "Update", quote).stream()
                .filter(body -> body.contains("quoting nobody")).toList(), found -> !found.isEmpty()).getFirst();
        assertThat(JsonPath.<Map<String, Object>>read(removal, "$.object")).doesNotContainKey("quote");
        assertThat(deliveryInboxes(JsonPath.read(removal, "$.id")))
                .contains(requireNonNull(remote.sharedInboxUri()).toString());
    }

    @Test
    void aQuoteOfARemoteStatusWaitsForItsAuthorsApprovalAndIsSentAgainOnceApproved() throws Exception {
        var alice = account("qalice");
        var remote = remote();
        var quoted = storeRemote(remote, new QuoteApproval(Set.of(QuoteApproval.Audience.PUBLIC), Set.of()));
        var quote = createStatus("qalice", Map.of("status", "quoting", "quoted_status_id", quoted.toString()));

        mockMvc.perform(withToken(get("/api/v1/statuses/" + quote), token("qalice")))
                .andExpect(jsonPath("$.quote.state").value("pending"))
                .andExpect(jsonPath("$.quote.quoted_status").isEmpty());
        var request = await().atMost(WAIT).until(() -> bodiesOfType(alice, "QuoteRequest", quote), found -> !found.isEmpty())
                .getFirst();
        var quoteUri = "https://elysium.example/users/qalice/statuses/" + quote;
        assertThat(JsonPath.<String>read(request, "$.id")).isEqualTo(quoteUri + "#quote_request");
        assertThat(JsonPath.<String>read(request, "$.object")).isEqualTo(remote.uri() + "/statuses/1");
        assertThat(JsonPath.<String>read(request, "$.instrument.id")).isEqualTo(quoteUri);
        assertThat(JsonPath.<String>read(request, "$.instrument.quote")).isEqualTo(remote.uri() + "/statuses/1");
        assertThat(deliveryInboxes(quoteUri + "#quote_request")).containsExactly(remote.inboxUri().toString());
        var create = await().atMost(WAIT).until(() -> bodiesOfType(alice, "Create", quote), found -> !found.isEmpty())
                .getFirst();
        assertThat(JsonPath.<String>read(create, "$.object.quote")).isEqualTo(remote.uri() + "/statuses/1");
        assertThat(JsonPath.<List<String>>read(create, "$.object.cc")).contains(remote.uri().toString());
        assertThat(JsonPath.<Map<String, Object>>read(create, "$.object"))
                .doesNotContainKeys("_misskey_quote", "quoteUri", "quoteUrl", "quoteAuthorization");
        assertThat(deliveryInboxes(quoteUri + "#create")).contains(requireNonNull(remote.sharedInboxUri()).toString());

        var stamp = URI.create(remote.uri() + "/quote_authorizations/1");
        assertThat(quotes.answerRequest(URI.create(quoteUri + "#quote_request"), remote.uri(), stamp)).isTrue();
        var update = await().atMost(WAIT).until(() -> bodiesOfType(alice, "Update", quote), found -> !found.isEmpty())
                .getFirst();
        assertThat(JsonPath.<String>read(update, "$.id")).startsWith(quoteUri + "#updates/");
        assertThat(JsonPath.<String>read(update, "$.object.quoteAuthorization")).isEqualTo(stamp.toString());
        assertThat(JsonPath.<String>read(update, "$.object._misskey_quote")).isEqualTo(remote.uri() + "/statuses/1");
        assertThat(Instant.parse(JsonPath.<String>read(update, "$.object.updated")))
                .isAfter(Instant.parse(JsonPath.<String>read(update, "$.object.published")));
        assertThat(deliveryInboxes(JsonPath.read(update, "$.id")))
                .contains(requireNonNull(remote.sharedInboxUri()).toString());
    }

    @Test
    void aPreviewShowsItsQuoteWithoutAskingForApproval() throws Exception {
        account("qbob");
        var local = createStatus("qbob", Map.of("status", "original"));
        var remote = storeRemote(remote(), new QuoteApproval(Set.of(QuoteApproval.Audience.PUBLIC), Set.of())).toString();
        var refused = createStatus("qbob", Map.of("status", "mine", "quote_approval_policy", "nobody"));

        preview(local).andExpect(status().isOk())
                .andExpect(jsonPath("$.quote.state").value("accepted"))
                .andExpect(jsonPath("$.quote.quoted_status.id").value(local))
                .andExpect(jsonPath("$.mentions").isEmpty());
        preview(remote).andExpect(status().isOk())
                .andExpect(jsonPath("$.quote.state").value("pending"))
                .andExpect(jsonPath("$.quote.quoted_status").isEmpty());
        preview(refused).andExpect(status().isUnprocessableContent());

        assertThat(jdbc.sql("SELECT count(*) FROM status WHERE text = 'a quote preview'").query(Long.class).single())
                .isZero();
        mockMvc.perform(withToken(get("/api/v1/statuses/" + local), token("qalice")))
                .andExpect(jsonPath("$.quotes_count").value(0));
    }

    private ResultActions preview(String quoted) throws Exception {
        return mockMvc.perform(withToken(post("/api/v1/statuses"), token("qalice"))
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .param("status", "a quote preview").param("quoted_status_id", quoted).param("preview", "true"));
    }

    @Test
    void aStatusFromAServerThatCantBeAskedIsQuotedWithoutWaiting() throws Exception {
        var alice = account("qalice");
        var remote = remote();
        var quoted = storeRemote(remote, null);
        var quote = createStatus("qalice", Map.of("status", "quoting", "quoted_status_id", quoted.toString()));

        mockMvc.perform(withToken(get("/api/v1/statuses/" + quote), token("qalice")))
                .andExpect(jsonPath("$.quote.state").value("accepted"));
        mockMvc.perform(withToken(get("/api/v1/statuses/" + quoted), token("qalice")))
                .andExpect(jsonPath("$.quote_approval.automatic[0]").value("unsupported_policy"))
                .andExpect(jsonPath("$.quote_approval.current_user").value("automatic"));
        var create = await().atMost(WAIT).until(() -> bodiesOfType(alice, "Create", quote), found -> !found.isEmpty())
                .getFirst();
        var quotedUri = remote.uri() + "/statuses/1";
        assertThat(JsonPath.<String>read(create, "$.object._misskey_quote")).isEqualTo(quotedUri);
        assertThat(JsonPath.<String>read(create, "$.object.quoteUri")).isEqualTo(quotedUri);
        assertThat(JsonPath.<String>read(create, "$.object.quoteUrl")).isEqualTo(quotedUri);
        assertThat(JsonPath.<List<String>>read(create, "$.object.tag[?(@.type == 'Link')].href")).containsExactly(quotedUri);
        assertThat(JsonPath.<Map<String, Object>>read(create, "$.object")).doesNotContainKey("quoteAuthorization");
    }

    @Test
    void aLocalQuoteNamesItsApprovalInItsNote() throws Exception {
        account("qalice");
        account("qbob");
        var quoted = createStatus("qbob", Map.of("status", "original"));
        var quote = createStatus("qalice", Map.of("status", "quoting", "quoted_status_id", quoted));

        // Nobody on another server follows alice, so the Note is fetched rather than sent.
        var note = mockMvc.perform(get("/users/qalice/statuses/" + quote).accept("application/activity+json"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        var create = "{\"object\":" + note + "}";
        var stamp = JsonPath.<String>read(create, "$.object.quoteAuthorization");
        assertThat(stamp).startsWith("https://elysium.example/users/qbob/quote_authorizations/");
        assertThat(JsonPath.<String>read(create, "$.object.interactionPolicy.canQuote.automaticApproval[0]"))
                .isEqualTo(PUBLIC);
        mockMvc.perform(get(URI.create(stamp).getPath()).accept("application/activity+json"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("QuoteAuthorization"))
                .andExpect(jsonPath("$.attributedTo").value("https://elysium.example/users/qbob"))
                .andExpect(jsonPath("$.interactingObject").value(JsonPath.<String>read(create, "$.object.id")))
                .andExpect(jsonPath("$.interactionTarget").value("https://elysium.example/users/qbob/statuses/" + quoted));
        mockMvc.perform(get(URI.create(stamp).getPath().replace("qbob", "qalice")).accept("application/activity+json"))
                .andExpect(status().isNotFound());
    }

    @Test
    void revokingARemoteQuoteDeletesItsApproval() throws Exception {
        var bob = account("qbob");
        var remote = remote();
        var quoted = createStatus("qbob", Map.of("status", "original"));
        var quoteUri = URI.create(remote.uri() + "/statuses/" + UUID.randomUUID());
        var quote = remoteStatuses.storeRemote(new RemoteStatus(quoteUri, null, remote.id(), "<p>quote</p>", null, null,
                Visibility.PUBLIC, false, null, Instant.now(), null, Map.of(), List.of(), List.of(),
                new RemoteQuote(URI.create("https://elysium.example/users/qbob/statuses/" + quoted), false, null), null))
                .orElseThrow();
        var answer = quotes.answerIncomingRequest(quote, UUID.fromString(quoted), URI.create(remote.uri() + "/request"),
                QuoteDecision.AUTOMATIC);
        var stamp = ((QuoteService.RequestAnswer.Accept) answer).stampId();
        var stampPath = "/users/qbob/quote_authorizations/" + stamp;
        mockMvc.perform(get(stampPath).accept("application/activity+json")).andExpect(status().isOk());

        revoke("qbob", quoted, quote.toString()).andExpect(status().isOk());

        mockMvc.perform(get(stampPath).accept("application/activity+json")).andExpect(status().isNotFound());
        var delete = await().atMost(WAIT).until(() -> bodiesOfType(bob, "Delete", stamp.toString()), found -> !found.isEmpty())
                .getFirst();
        assertThat(JsonPath.<String>read(delete, "$.object.type")).isEqualTo("QuoteAuthorization");
        assertThat(JsonPath.<Map<String, Object>>read(delete, "$.object")).containsOnlyKeys("id", "type");
        assertThat(deliveryInboxes(JsonPath.read(delete, "$.id")))
                .contains(requireNonNull(remote.sharedInboxUri()).toString());
    }

    @Test
    void blockingSomeoneRevokesTheirQuotes() throws Exception {
        var alice = account("qalice");
        account("qbob");
        account("qcarol");
        var quoted = createStatus("qbob", Map.of("status", "original"));
        var quote = createStatus("qalice", Map.of("status", "quoting", "quoted_status_id", quoted));
        var ofCarol = createStatus("qalice", Map.of("status", "quoting carol",
                "quoted_status_id", createStatus("qcarol", Map.of("status", "another"))));

        mockMvc.perform(withToken(post("/api/v1/accounts/" + alice.id() + "/block"), token("qbob")))
                .andExpect(status().isOk());

        await().atMost(WAIT).untilAsserted(() -> mockMvc.perform(withToken(get("/api/v1/statuses/" + quote), token("qalice")))
                .andExpect(jsonPath("$.quote.state").value("revoked")));
        mockMvc.perform(withToken(get("/api/v1/statuses/" + quoted), token("qbob")))
                .andExpect(jsonPath("$.quotes_count").value(0));
        mockMvc.perform(withToken(get("/api/v1/statuses/" + ofCarol), token("qalice")))
                .andExpect(jsonPath("$.quote.state").value("accepted"));
    }

    @Test
    void blockingASuspendedQuoterStillTellsFollowersItsApprovalIsGone() throws Exception {
        var bob = account("qbob");
        var remote = remote();
        var quoted = createStatus("qbob", Map.of("status", "original"));
        var stamp = approvedRemoteQuote(remote, quoted);
        var follower = remote();
        jdbc.sql("""
                        INSERT INTO follow (id, follower_id, followed_id, state, activity_uri)
                        VALUES (:id, :follower, :followed, 'accepted', :activity)
                        """)
                .param("id", UUID.randomUUID())
                .param("follower", follower.id())
                .param("followed", bob.id())
                .param("activity", follower.uri() + "#follows/" + UUID.randomUUID())
                .update();
        actors.suspend(remote.id());

        blocks.block(bob, actors.findById(remote.id()).orElseThrow());

        // Nothing is sent to a suspended actor, but the quoted author's followers may have seen the quote.
        var delete = await().atMost(WAIT).until(() -> bodiesOfType(bob, "Delete", stamp.toString()), found -> !found.isEmpty())
                .getFirst();
        assertThat(deliveryInboxes(JsonPath.read(delete, "$.id")))
                .containsExactly(requireNonNull(follower.sharedInboxUri()).toString());
    }

    @Test
    void blockingSomeoneWhoseQuoteWaitsForReviewRejectsTheirRequest() throws Exception {
        var bob = account("qbob");
        var remote = remote();
        var quoted = createStatus("qbob", Map.of("status", "original"));
        var quote = remoteQuote(remote, quoted);
        var requestUri = remote.uri() + "/requests/" + UUID.randomUUID();
        assertThat(quotes.answerIncomingRequest(quote, UUID.fromString(quoted), URI.create(requestUri), QuoteDecision.MANUAL))
                .isInstanceOf(QuoteService.RequestAnswer.Wait.class);

        mockMvc.perform(withToken(post("/api/v1/accounts/" + remote.id() + "/block"), token("qbob")))
                .andExpect(status().isOk());

        var reject = await().atMost(WAIT).until(() -> bodiesOfType(bob, "Reject", "quote_requests").stream()
                        .filter(body -> JsonPath.<String>read(body, "$.object.id").equals(requestUri)).toList(),
                found -> !found.isEmpty()).getFirst();
        assertThat(deliveryInboxes(JsonPath.read(reject, "$.id"))).containsExactly(remote.inboxUri().toString());
        assertThat(quotes.find(quote).orElseThrow().state()).isEqualTo(QuoteState.REVOKED);
    }

    @Test
    void blockingARemoteQuoterDeletesItsApproval() throws Exception {
        var bob = account("qbob");
        var remote = remote();
        var quoted = createStatus("qbob", Map.of("status", "original"));
        var stamp = approvedRemoteQuote(remote, quoted);

        mockMvc.perform(withToken(post("/api/v1/accounts/" + remote.id() + "/block"), token("qbob")))
                .andExpect(status().isOk());

        var delete = await().atMost(WAIT).until(() -> bodiesOfType(bob, "Delete", stamp.toString()), found -> !found.isEmpty())
                .getFirst();
        assertThat(JsonPath.<String>read(delete, "$.object.type")).isEqualTo("QuoteAuthorization");
        assertThat(deliveryInboxes(JsonPath.read(delete, "$.id")))
                .contains(requireNonNull(remote.sharedInboxUri()).toString());
        mockMvc.perform(get("/users/qbob/quote_authorizations/" + stamp).accept("application/activity+json"))
                .andExpect(status().isNotFound());
    }

    @Test
    void anApprovalOfAFollowersOnlyQuoteIsNotServedToAnyone() throws Exception {
        account("qbob");
        var quoted = createStatus("qbob", Map.of("status", "original"));
        var quote = createStatus("qalice", Map.of("status", "quoting", "quoted_status_id", quoted, "visibility", "private"));
        var stamp = jdbc.sql("SELECT stamp_id FROM status_quote WHERE status_id = :id")
                .param("id", UUID.fromString(quote)).query(UUID.class).single();

        mockMvc.perform(get("/users/qbob/quote_authorizations/" + stamp).accept("application/activity+json"))
                .andExpect(status().isNotFound());
    }

    @Test
    void deletingAQuoteRemovesItsRecord() throws Exception {
        account("qbob");
        var quoted = createStatus("qbob", Map.of("status", "original"));
        var quote = createStatus("qalice", Map.of("status", "quoting", "quoted_status_id", quoted));

        mockMvc.perform(withToken(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete(
                        "/api/v1/statuses/" + quote), token("qalice")))
                .andExpect(status().isOk());

        assertThat(quotes.find(UUID.fromString(quote))).isEmpty();
        mockMvc.perform(withToken(get("/api/v1/statuses/" + quoted), token("qbob")))
                .andExpect(jsonPath("$.quotes_count").value(0));
    }

    @Test
    void reportsApiVersionSevenForQuotes() throws Exception {
        mockMvc.perform(get("/api/v2/instance"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.domain").value("elysium.example"))
                .andExpect(jsonPath("$.api_versions.mastodon").value(7));
    }

    @Test
    void aQuoteOfAStatusWhoseAuthorReviewsQuotesWaitsForThem() throws Exception {
        var alice = account("qalice");
        account("qbob");
        var quoted = createStatus("qbob", Map.of("status", "original", "quote_approval_policy", "nobody",
                "quote_others", "review"));
        mockMvc.perform(withToken(get("/api/v1/statuses/" + quoted), token("qalice")))
                .andExpect(jsonPath("$.quote_approval.automatic").isEmpty())
                .andExpect(jsonPath("$.quote_approval.manual[0]").value("public"))
                .andExpect(jsonPath("$.quote_approval.current_user").value("manual"));
        mockMvc.perform(get("/users/qbob/statuses/" + quoted).accept("application/activity+json"))
                .andExpect(jsonPath("$.interactionPolicy.canQuote.automaticApproval[0]")
                        .value("https://elysium.example/users/qbob"))
                .andExpect(jsonPath("$.interactionPolicy.canQuote.manualApproval[0]").value(PUBLIC));

        var quote = createStatus("qalice", Map.of("status", "look", "quoted_status_id", quoted));

        mockMvc.perform(withToken(get("/api/v1/statuses/" + quote), token("qalice")))
                .andExpect(jsonPath("$.quote.state").value("pending"))
                .andExpect(jsonPath("$.quote.quoted_status").isEmpty());
        await().atMost(WAIT).untilAsserted(() -> mockMvc.perform(
                        withToken(get("/api/v1/notifications").param("types[]", "pending.quote"), token("qbob")))
                .andExpect(jsonPath("$[0].type").value("pending.quote"))
                .andExpect(jsonPath("$[0].status.id").value(quote)));
        mockMvc.perform(withToken(get("/api/v1/interaction_requests"), token("qbob")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(quote))
                .andExpect(jsonPath("$[0].type").value("quote"))
                .andExpect(jsonPath("$[0].account.id").value(alice.id().toString()))
                .andExpect(jsonPath("$[0].status.id").value(quoted))
                .andExpect(jsonPath("$[0].quote.id").value(quote))
                .andExpect(jsonPath("$[0].accepted_at").doesNotExist())
                .andExpect(jsonPath("$[0].rejected_at").doesNotExist());
        mockMvc.perform(withToken(get("/api/v1/interaction_requests").param("quotes", "false"), token("qbob")))
                .andExpect(jsonPath("$.length()").value(0));
        mockMvc.perform(withToken(get("/api/v1/interaction_requests").param("status_id", quote), token("qbob")))
                .andExpect(jsonPath("$.length()").value(0));
        mockMvc.perform(withToken(get("/api/v1/interaction_requests/" + quote), token("qalice")))
                .andExpect(status().isNotFound());
        mockMvc.perform(withToken(post("/api/v1/interaction_requests/" + quote + "/authorize"), token("qalice")))
                .andExpect(status().isNotFound());

        mockMvc.perform(withToken(post("/api/v1/interaction_requests/" + quote + "/reject"), token("qbob")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rejected_at").exists());
        mockMvc.perform(withToken(get("/api/v1/statuses/" + quote), token("qalice")))
                .andExpect(jsonPath("$.quote.state").value("rejected"));
        mockMvc.perform(withToken(get("/api/v1/interaction_requests"), token("qbob")))
                .andExpect(jsonPath("$.length()").value(0));
        await().atMost(WAIT).untilAsserted(() -> mockMvc.perform(
                        withToken(get("/api/v1/notifications").param("types[]", "pending.quote"), token("qbob")))
                .andExpect(jsonPath("$.length()").value(0)));

        var rejectedAt = jdbc.sql("SELECT decided_at FROM status_quote WHERE status_id = :id")
                .param("id", UUID.fromString(quote)).query(Instant.class).single();
        mockMvc.perform(withToken(post("/api/v1/interaction_requests/" + quote + "/authorize"), token("qbob")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accepted_at").exists())
                .andExpect(jsonPath("$.rejected_at").doesNotExist());
        assertThat(jdbc.sql("SELECT decided_at FROM status_quote WHERE status_id = :id")
                .param("id", UUID.fromString(quote)).query(Instant.class).single()).isAfterOrEqualTo(rejectedAt);
        mockMvc.perform(withToken(get("/api/v1/statuses/" + quote), token("qalice")))
                .andExpect(jsonPath("$.quote.state").value("accepted"))
                .andExpect(jsonPath("$.quote.quoted_status.id").value(quoted));
        await().atMost(WAIT).untilAsserted(() -> mockMvc.perform(
                        withToken(get("/api/v1/notifications").param("types[]", "quote"), token("qbob")))
                .andExpect(jsonPath("$[0].status.id").value(quote)));
        mockMvc.perform(withToken(post("/api/v1/interaction_requests/" + quote + "/reject"), token("qbob")))
                .andExpect(status().isNotFound());
    }

    @Test
    void theAccountChoosesWhetherItReviewsOrRejectsOtherQuotes() throws Exception {
        mockMvc.perform(withToken(patch("/api/v1/accounts/update_credentials"), token("qbob"))
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("source[quote_policy]", "followers")
                        .param("source[quote_others]", "review"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source.quote_others").value("review"))
                .andExpect(jsonPath("$.source.quote_policy").value("followers"));
        var reviewed = createStatus("qbob", Map.of("status", "by default"));
        var automatic = createStatus("qbob", Map.of("status", "not reviewed", "quote_others", "reject"));
        mockMvc.perform(withToken(get("/api/v1/statuses/" + reviewed), token("qbob")))
                .andExpect(jsonPath("$.quote_approval.automatic[0]").value("followers"))
                .andExpect(jsonPath("$.quote_approval.manual[0]").value("public"));
        mockMvc.perform(withToken(get("/api/v1/statuses/" + automatic), token("qbob")))
                .andExpect(jsonPath("$.quote_approval.automatic[0]").value("followers"))
                .andExpect(jsonPath("$.quote_approval.manual").isEmpty());

        mockMvc.perform(withToken(put("/api/v1/statuses/" + reviewed + "/interaction_policy"), token("qbob"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"quote_approval_policy\":\"nobody\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.quote_approval.automatic").isEmpty())
                .andExpect(jsonPath("$.quote_approval.manual[0]").value("public"));
        mockMvc.perform(withToken(put("/api/v1/statuses/" + reviewed + "/interaction_policy"), token("qbob"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"quote_others\":\"reject\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.quote_approval.automatic").isEmpty())
                .andExpect(jsonPath("$.quote_approval.manual").isEmpty());
        mockMvc.perform(withToken(put("/api/v1/statuses/" + automatic), token("qbob"))
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("status", "edited")
                        .param("quote_others", "review"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.quote_approval.manual[0]").value("public"));
        mockMvc.perform(withToken(put("/api/v1/statuses/" + automatic), token("qbob"))
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("status", "edited again"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.quote_approval.manual[0]").value("public"));
    }

    @Test
    void anAuthorCanApproveFollowersQuotesAutomaticallyAndReviewOthers() throws Exception {
        var bob = account("qbob");
        account("qcarol");
        var quoted = createStatus("qbob", Map.of("status", "original", "quote_approval_policy", "followers",
                "quote_others", "review"));
        mockMvc.perform(withToken(get("/api/v1/statuses/" + quoted), token("qcarol")))
                .andExpect(jsonPath("$.quote_approval.automatic[0]").value("followers"))
                .andExpect(jsonPath("$.quote_approval.manual[0]").value("public"))
                .andExpect(jsonPath("$.quote_approval.current_user").value("manual"));
        mockMvc.perform(get("/users/qbob/statuses/" + quoted).accept("application/activity+json"))
                .andExpect(jsonPath("$.interactionPolicy.canQuote.automaticApproval[0]")
                        .value("https://elysium.example/users/qbob/followers"))
                .andExpect(jsonPath("$.interactionPolicy.canQuote.manualApproval[0]").value(PUBLIC));
        mockMvc.perform(withToken(post("/api/v1/accounts/" + bob.id() + "/follow"), token("qalice")))
                .andExpect(status().isOk());

        var fromFollower = createStatus("qalice", Map.of("status", "follower", "quoted_status_id", quoted));
        var fromOther = createStatus("qcarol", Map.of("status", "other", "quoted_status_id", quoted));

        mockMvc.perform(withToken(get("/api/v1/statuses/" + fromFollower), token("qalice")))
                .andExpect(jsonPath("$.quote.state").value("accepted"));
        mockMvc.perform(withToken(get("/api/v1/statuses/" + fromOther), token("qcarol")))
                .andExpect(jsonPath("$.quote.state").value("pending"));
        mockMvc.perform(withToken(get("/api/v1/interaction_requests"), token("qbob")))
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(fromOther));
        mockMvc.perform(withToken(patch("/api/v1/accounts/update_credentials"), token("qbob"))
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("source[quote_others]", "followers"))
                .andExpect(status().isUnprocessableContent());
    }

    @Test
    void narrowingAPublicPolicyUsesTheAccountsDefaultForOtherQuotes() throws Exception {
        mockMvc.perform(withToken(patch("/api/v1/accounts/update_credentials"), token("qbob"))
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("source[quote_others]", "review"))
                .andExpect(status().isOk());
        var id = createStatus("qbob", Map.of("status", "anyone", "quote_approval_policy", "public"));

        mockMvc.perform(withToken(put("/api/v1/statuses/" + id + "/interaction_policy"), token("qbob"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"quote_approval_policy\":\"followers\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.quote_approval.automatic[0]").value("followers"))
                .andExpect(jsonPath("$.quote_approval.manual[0]").value("public"));
    }

    @Test
    void aLocalQuoteCanBeAskedForAgain() throws Exception {
        account("qbob");
        var quoted = createStatus("qbob", Map.of("status", "original", "quote_approval_policy", "nobody",
                "quote_others", "review"));
        var quote = createStatus("qalice", Map.of("status", "look", "quoted_status_id", quoted));
        mockMvc.perform(withToken(post("/api/v1/interaction_requests/" + quote + "/reject"), token("qbob")))
                .andExpect(status().isOk());

        askAgain("qalice", quote).andExpect(status().isUnprocessableContent());
        askAgain("qbob", quote).andExpect(status().isNotFound());
        askedLongAgo(quote);
        askAgain("qalice", quote).andExpect(status().isOk())
                .andExpect(jsonPath("$.quote.state").value("pending"));
        mockMvc.perform(withToken(get("/api/v1/interaction_requests"), token("qbob")))
                .andExpect(jsonPath("$[0].id").value(quote));
        await().atMost(WAIT).untilAsserted(() -> mockMvc.perform(
                        withToken(get("/api/v1/notifications").param("types[]", "pending.quote"), token("qbob")))
                .andExpect(jsonPath("$[0].status.id").value(quote)));

        mockMvc.perform(withToken(put("/api/v1/statuses/" + quoted + "/interaction_policy"), token("qbob"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"quote_approval_policy\":\"public\"}"))
                .andExpect(status().isOk());
        askedLongAgo(quote);
        askAgain("qalice", quote).andExpect(status().isOk())
                .andExpect(jsonPath("$.quote.state").value("accepted"));
        askAgain("qalice", quote).andExpect(status().isUnprocessableContent());
    }

    @Test
    void aRemoteQuoteIsAskedForAgainUnderANewId() throws Exception {
        var alice = account("qalice");
        var remote = remote();
        var quoted = storeRemote(remote, new QuoteApproval(Set.of(QuoteApproval.Audience.PUBLIC), Set.of()));
        var quote = createStatus("qalice", Map.of("status", "quoting", "quoted_status_id", quoted.toString()));
        var quoteUri = "https://elysium.example/users/qalice/statuses/" + quote;
        jdbc.sql("UPDATE status_quote SET state = 'rejected' WHERE status_id = :id")
                .param("id", UUID.fromString(quote)).update();
        askedLongAgo(quote);

        askAgain("qalice", quote).andExpect(status().isOk())
                .andExpect(jsonPath("$.quote.state").value("pending"));

        var requests = await().atMost(WAIT).until(() -> bodiesOfType(alice, "QuoteRequest", quote),
                found -> found.size() == 2);
        var ids = requests.stream().map(body -> JsonPath.<String>read(body, "$.id")).toList();
        assertThat(ids).contains(quoteUri + "#quote_request")
                .anyMatch(id -> id.matches(java.util.regex.Pattern.quote(quoteUri + "#quote_request/") + "\\d+"));
        var retried = ids.stream().filter(id -> !id.equals(quoteUri + "#quote_request")).findFirst().orElseThrow();
        assertThat(deliveryInboxes(retried)).containsExactly(remote.inboxUri().toString());

        mockMvc.perform(withToken(delete("/api/v1/statuses/" + quote), token("qalice"))).andExpect(status().isOk());
        await().atMost(WAIT).until(() -> bodiesOfType(alice, "QuoteRequest", quote), List::isEmpty);
    }

    @Test
    void aQuoteLinksWhatItQuotesInEachLanguage() throws Exception {
        account("qalice");
        account("qbob");
        var quoted = createStatus("qbob", Map.of("status", "original"));
        var quote = createStatus("qalice", Map.of("status", "look at this", "language", "en",
                "translations[fr][status]", "regarde ça", "quoted_status_id", quoted));
        var fallback = "<p class=\"quote-inline\">RE: <a href=\"https://elysium.example/users/qbob/statuses/" + quoted;

        mockMvc.perform(withToken(post("/api/v1/statuses/" + quote + "/translate").param("lang", "fr"), token("qalice")))
                .andExpect(jsonPath("$.content", startsWith(fallback)))
                .andExpect(jsonPath("$.content", containsString("<p>regarde ça</p>")));
        // An edit that keeps the translations renders them again, and keeps the quote.
        edit("qalice", quote, Map.of("status", "edited", "language", "en")).andExpect(status().isOk());
        mockMvc.perform(withToken(post("/api/v1/statuses/" + quote + "/translate").param("lang", "fr"), token("qalice")))
                .andExpect(jsonPath("$.content", startsWith(fallback)));
    }

    private org.springframework.test.web.servlet.ResultActions edit(
            String username, String status, Map<String, String> parameters) throws Exception {
        var request = withToken(put("/api/v1/statuses/" + status), token(username))
                .contentType(MediaType.APPLICATION_FORM_URLENCODED);
        parameters.forEach(request::param);
        return mockMvc.perform(request);
    }

    private List<UUID> silentMentions(String status) {
        return jdbc.sql("SELECT actor_id FROM status_mention WHERE status_id = :id AND silent")
                .param("id", UUID.fromString(status)).query((rs, _) -> rs.getObject(1, UUID.class)).list();
    }

    private org.springframework.test.web.servlet.ResultActions askAgain(String username, String quote) throws Exception {
        return mockMvc.perform(withToken(post("/api/v1/statuses/" + quote + "/quote/request"), token(username)));
    }

    private void askedLongAgo(String quote) {
        jdbc.sql("UPDATE status_quote SET requested_at = now() - interval '2 hours' WHERE status_id = :id")
                .param("id", UUID.fromString(quote)).update();
    }

    private org.springframework.test.web.servlet.ResultActions quote(String username, String quoted) throws Exception {
        return mockMvc.perform(withToken(post("/api/v1/statuses"), token(username))
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .param("status", "quoting")
                .param("quoted_status_id", quoted));
    }

    private org.springframework.test.web.servlet.ResultActions revoke(String username, String quoted, String quoting)
            throws Exception {
        return mockMvc.perform(withToken(post("/api/v1/statuses/" + quoted + "/quotes/" + quoting + "/revoke"),
                token(username)));
    }

    private UUID remoteQuote(Actor author, String quoted) {
        return remoteStatuses.storeRemote(new RemoteStatus(URI.create(author.uri() + "/statuses/" + UUID.randomUUID()), null,
                author.id(), "<p>quote</p>", null, null, Visibility.PUBLIC, false, null, Instant.now(), null, Map.of(),
                List.of(), List.of(),
                new RemoteQuote(URI.create("https://elysium.example/users/qbob/statuses/" + quoted), false, null), null))
                .orElseThrow();
    }

    /**
     * @return the {@code QuoteAuthorization}'s ID
     */
    private UUID approvedRemoteQuote(Actor author, String quoted) {
        var answer = quotes.answerIncomingRequest(remoteQuote(author, quoted), UUID.fromString(quoted),
                URI.create(author.uri() + "/requests/" + UUID.randomUUID()), QuoteDecision.AUTOMATIC);
        return ((QuoteService.RequestAnswer.Accept) answer).stampId();
    }

    private UUID storeRemote(Actor author, @Nullable QuoteApproval policy) {
        jdbc.sql("DELETE FROM status WHERE uri = :uri").param("uri", author.uri() + "/statuses/1").update();
        return remoteStatuses.storeRemote(new RemoteStatus(URI.create(author.uri() + "/statuses/1"), null, author.id(),
                "<p>remote</p>", null, null, Visibility.PUBLIC, false, null, Instant.now(), null, Map.of(), List.of(),
                List.of(), null, policy)).orElseThrow();
    }

    private Actor remote() {
        var domain = "q" + UUID.randomUUID() + ".test";
        var uri = URI.create("https://" + domain + "/users/" + UUID.randomUUID());
        return actors.upsertRemote(new RemoteActorProfile(
                uri, "dave", domain, URI.create(uri + "/inbox"), null, URI.create("https://" + domain + "/inbox"), null,
                URI.create(uri + "/followers")));
    }

    /**
     * @param status a status whose ID the activity has to contain
     */
    private List<String> bodiesOfType(Actor actor, String type, String status) {
        return jdbc.sql("SELECT body FROM outbound_activity WHERE actor_id = :actorId AND activity_id LIKE :status")
                .param("actorId", actor.id())
                .param("status", "%" + status + "%")
                .query((rs, _) -> rs.getString(1))
                .list()
                .stream()
                .filter(body -> JsonPath.<String>read(body, "$.type").equals(type))
                .toList();
    }

    private List<@Nullable String> deliveryInboxes(String activityId) {
        return jdbc.sql("""
                        SELECT convert_from(task_data, 'UTF8')::json ->> 'inbox' FROM scheduled_tasks
                        WHERE task_name = 'activity-delivery'
                          AND convert_from(task_data, 'UTF8')::json ->> 'activityId' = :id
                        """)
                .param("id", activityId)
                .query(String.class)
                .list();
    }

    private String createStatus(String username, Map<String, String> parameters) throws Exception {
        var request = withToken(post("/api/v1/statuses"), token(username)).contentType(MediaType.APPLICATION_FORM_URLENCODED);
        parameters.forEach(request::param);
        var body = mockMvc.perform(request).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.id");
    }

    private Actor account(String username) throws Exception {
        token(username);
        return actors.findLocalByUsername(username).orElseThrow();
    }

    private static MockHttpServletRequestBuilder withToken(MockHttpServletRequestBuilder request, String token) {
        return request.header("Authorization", "Bearer " + token);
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
