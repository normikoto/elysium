package dev.biribiri.elysium;

import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.moderation.IpBlock;
import dev.biribiri.elysium.moderation.IpBlocks;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The admin API and page for IP blocks, and refusing every request from an address. What blocks do to sign-ups is tested in
 * {@code IpBlockSignUpIntegrationTests}.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = {
        "elysium.instance.base-url=https://ipblocks.example",
        "elysium.jobs.worker-enabled=false"
})
@AutoConfigureMockMvc
class IpBlocksIntegrationTests {

    private static final String PATH = "/api/v1/admin/ip_blocks";
    private static final String PAGE = "/admin/ip-blocks";
    private static final String PASSWORD = "correct horse battery staple";
    private static final String ADMIN = "ipadmin";
    private static final String USER = "ipuser";
    /** Where MockMvc's requests come from. */
    private static final String OWN_ADDRESS = "127.0.0.1";

    /**
     * Logging in is slow because of Argon2, so each token is only created once.
     */
    private static final Map<String, String> TOKENS = new HashMap<>();

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcClient jdbc;
    @Autowired
    private ActorService actors;
    @Autowired
    private IpBlocks blocks;

    @BeforeEach
    void setUp() throws Exception {
        removeBlocks();
        TestAccounts.makeSureAnAccountExists(actors);
        ensureAccount(ADMIN);
        ensureAccount(USER);
        TestAccounts.makeAdmin(jdbc, actors.findLocalByUsername(ADMIN).orElseThrow().id());
    }

    @AfterEach
    void removeBlocks() {
        blocks.all().forEach(block -> blocks.delete(block.id()));
    }

    // The API

    @Test
    void createsFromAFormOrJson() throws Exception {
        mockMvc.perform(withToken(post(PATH), write())
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("ip", "192.0.2.7/24")
                        .param("severity", "no_access")
                        .param("comment", "Spam")
                        .param("expires_in", "3600"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").isString())
                .andExpect(jsonPath("$.ip").value("192.0.2.0/24"))
                .andExpect(jsonPath("$.severity").value("no_access"))
                .andExpect(jsonPath("$.comment").value("Spam"))
                .andExpect(jsonPath("$.created_at").isString())
                .andExpect(jsonPath("$.expires_at").isString());
        create("""
                {"ip": "2001:db8::1", "severity": "sign_up_block"}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ip").value("2001:db8::1/128"))
                .andExpect(jsonPath("$.comment").value(""))
                .andExpect(jsonPath("$.expires_at").value(nullValue()));

        assertThat(blocks.all()).hasSize(2);
        assertThat(blocks.all().getLast().expiresAt())
                .isCloseTo(Instant.now().plusSeconds(3600), within(Duration.ofMinutes(1)));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"severity\": \"no_access\"}",
            "{\"ip\": \"192.0.2.1\"}",
            "{\"ip\": \"example.com\", \"severity\": \"no_access\"}",
            "{\"ip\": \"192.0.2.1\", \"severity\": \"suspend\"}",
            "{\"ip\": \"192.0.2.1\", \"severity\": \"no_access\", \"expires_in\": 0}",
            "{\"ip\": \"192.0.2.1\", \"severity\": \"no_access\", \"comment\": \"\\u0000\"}",
    })
    void refusesInvalidBlocks(String body) throws Exception {
        create(body).andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.error").isString());
        assertThat(blocks.all()).isEmpty();
    }

    @Test
    void aRangeOnlyHasOneBlock() throws Exception {
        blocks.create("192.0.2.0/24", IpBlock.Severity.NO_ACCESS, null, null, OWN_ADDRESS);
        var other = blocks.create("192.0.3.0/24", IpBlock.Severity.NO_ACCESS, null, null, OWN_ADDRESS);

        create("""
                {"ip": "192.0.2.9/24", "severity": "sign_up_block"}""")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error").value(containsString("already a block on 192.0.2.0/24")));
        update(other, "{\"ip\": \"192.0.2.0/24\"}").andExpect(status().isUnprocessableContent());

        assertThat(blocks.find(other.id())).contains(other);
    }

    @Test
    void anExpiredBlockIsGoneAndItsRangeCanBeBlockedAgain() throws Exception {
        var expired = blocks.create("192.0.2.1", IpBlock.Severity.NO_ACCESS, null, null, OWN_ADDRESS);
        jdbc.sql("UPDATE ip_block SET expires_at = now() - interval '1 second'").update();

        mockMvc.perform(withToken(get(PATH), read())).andExpect(jsonPath("$", hasSize(0)));
        mockMvc.perform(withToken(get(PATH + "/" + expired.id()), read())).andExpect(status().isNotFound());
        update(expired, "{\"comment\": \"Late\"}").andExpect(status().isNotFound());
        create("""
                {"ip": "192.0.2.1", "severity": "sign_up_block"}""").andExpect(status().isOk());
    }

    @Test
    void changesOnlyWhatItsGiven() throws Exception {
        var expiresAt = Instant.now().plus(Duration.ofDays(1));
        var block = blocks.create("192.0.2.1", IpBlock.Severity.SIGN_UP_BLOCK, "Spam", expiresAt, OWN_ADDRESS);

        update(block, "{\"severity\": \"no_access\", \"ip\": \"192.0.2.0/28\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(block.id().toString()))
                .andExpect(jsonPath("$.ip").value("192.0.2.0/28"))
                .andExpect(jsonPath("$.severity").value("no_access"))
                .andExpect(jsonPath("$.comment").value("Spam"))
                .andExpect(jsonPath("$.expires_at").isString());
        mockMvc.perform(withToken(put(PATH + "/" + block.id()), write())
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("comment", "")
                        .param("expires_in", ""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.severity").value("no_access"))
                .andExpect(jsonPath("$.comment").value(""))
                .andExpect(jsonPath("$.expires_at").value(nullValue()));
    }

    @Test
    void readsPagesAndDeletesBlocks() throws Exception {
        var first = blocks.create("192.0.2.1", IpBlock.Severity.NO_ACCESS, null, null, OWN_ADDRESS).id();
        waitForTheNextMillisecond();
        var second = blocks.create("192.0.2.2", IpBlock.Severity.NO_ACCESS, null, null, OWN_ADDRESS).id();

        mockMvc.perform(withToken(get(PATH + "/" + first), read()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ip").value("192.0.2.1/32"));
        mockMvc.perform(withToken(get(PATH).param("limit", "1"), read()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value(second.toString()))
                .andExpect(header().string("Link", containsString("max_id=" + second)));

        mockMvc.perform(withToken(delete(PATH + "/" + first), write()))
                .andExpect(status().isOk())
                .andExpect(content().json("{}"));
        mockMvc.perform(withToken(delete(PATH + "/" + first), write())).andExpect(status().isNotFound());
        assertThat(blocks.all()).hasSize(1);
    }

    @Test
    void needsAnAdminsTokenWithTheRightScope() throws Exception {
        mockMvc.perform(get(PATH)).andExpect(status().isUnauthorized());
        mockMvc.perform(withToken(get(PATH), write())).andExpect(status().isForbidden());
        mockMvc.perform(withToken(post(PATH), read())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ip\": \"192.0.2.1\", \"severity\": \"no_access\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(withToken(get(PATH), token(USER, "admin:read:ip_blocks read"))).andExpect(status().isForbidden());
        mockMvc.perform(withToken(get(PATH), token(ADMIN, "admin:read"))).andExpect(status().isOk());
        assertThat(blocks.all()).isEmpty();
    }

    @Test
    void anAdminCantCutThemselvesOff() throws Exception {
        create("{\"ip\": \"127.0.0.0/8\", \"severity\": \"no_access\"}")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error").value(containsString("your own address, 127.0.0.1")));

        var block = blocks.create("127.0.0.0/8", IpBlock.Severity.SIGN_UP_BLOCK, null, null, OWN_ADDRESS);
        update(block, "{\"severity\": \"no_access\"}").andExpect(status().isUnprocessableContent());
        assertThat(blocks.find(block.id())).contains(block);
    }

    // The page

    @Test
    void addsChangesAndRemovesABlockOnThePage() throws Exception {
        var session = logIn(ADMIN);

        mockMvc.perform(post(PAGE).session(session).with(csrf())
                        .param("ip", "192.0.2.0/24")
                        .param("severity", "sign_up_block")
                        .param("comment", "Many <b>accounts</b>")
                        .param("expires", "2w"))
                .andExpect(redirectedUrl(PAGE));
        var block = blocks.all().getFirst();
        assertThat(block.expiresAt()).isCloseTo(Instant.now().plus(Duration.ofDays(14)), within(Duration.ofMinutes(1)));
        mockMvc.perform(get(PAGE).session(session))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("192.0.2.0/24")))
                .andExpect(content().string(containsString("Many &lt;b&gt;accounts&lt;/b&gt;")))
                .andExpect(content().string(containsString("Your address is <strong>127.0.0.1</strong>")));

        mockMvc.perform(post(PAGE + "/" + block.id()).session(session).with(csrf())
                        .param("severity", "no_access")
                        .param("comment", "")
                        .param("expires", ""))
                .andExpect(redirectedUrl(PAGE));
        var changed = blocks.find(block.id()).orElseThrow();
        assertThat(changed.severity()).isEqualTo(IpBlock.Severity.NO_ACCESS);
        assertThat(changed.comment()).isEmpty();
        assertThat(changed.expiresAt()).as("keeps its expiry").isEqualTo(block.expiresAt());
        mockMvc.perform(post(PAGE + "/" + block.id()).session(session).with(csrf())
                        .param("severity", "no_access")
                        .param("expires", "never"))
                .andExpect(redirectedUrl(PAGE));
        assertThat(blocks.find(block.id()).orElseThrow().expiresAt()).isNull();

        mockMvc.perform(post(PAGE + "/" + block.id() + "/delete").session(session).with(csrf()))
                .andExpect(redirectedUrl(PAGE));
        assertThat(blocks.all()).isEmpty();
    }

    @Test
    void showsWhyABlockWasRefusedOnThePage() throws Exception {
        mockMvc.perform(post(PAGE).session(logIn(ADMIN)).with(csrf())
                        .param("ip", "example.com")
                        .param("severity", "no_access")
                        .param("expires", "never"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(content().string(containsString("Enter an IP address")))
                .andExpect(content().string(containsString("value=\"example.com\"")))
                .andExpect(content().string(containsString("value=\"no_access\" selected")))
                .andExpect(content().string(containsString("value=\"never\" selected")))
                .andExpect(content().string(not(containsString("value=\"1y\" selected"))));
    }

    @Test
    void onlyAdminsCanUseThePage() throws Exception {
        var session = logIn(USER);

        mockMvc.perform(get(PAGE).session(session)).andExpect(status().isForbidden());
        mockMvc.perform(post(PAGE).session(session).with(csrf()).param("ip", "192.0.2.1").param("severity", "no_access"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post(PAGE).session(logIn(ADMIN)).param("ip", "192.0.2.1").param("severity", "no_access"))
                .andExpect(status().isForbidden());
        assertThat(blocks.all()).isEmpty();
    }

    // Refusing requests

    @Test
    void noAccessRefusesEveryRequest() throws Exception {
        var token = token(ADMIN, "read");
        var block = blocks.create("203.0.113.0/24", IpBlock.Severity.NO_ACCESS, null, null, OWN_ADDRESS);

        for (var request : new MockHttpServletRequestBuilder[]{
                get("/"),
                get("/login"),
                get("/css/no-such-file.css"),
                withToken(get("/api/v1/accounts/verify_credentials"), token),
                get("/api/v1/instance/"),
                post("/oauth/token"),
                get("/.well-known/webfinger").param("resource", "acct:" + ADMIN + "@ipblocks.example"),
                get("/users/" + ADMIN).accept("application/activity+json"),
                post("/inbox").contentType("application/activity+json").content("{}")}) {
            from("203.0.113.9", request)
                    .andExpect(status().isForbidden())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_PLAIN))
                    .andExpect(content().string(containsString("Forbidden")));
        }
        from("203.0.114.9", get("/")).andExpect(status().isOk());

        blocks.delete(block.id());
        from("203.0.113.9", get("/")).andExpect(status().isOk());
    }

    @Test
    void otherBlocksOnlyAffectSignUps() throws Exception {
        blocks.create("203.0.113.1", IpBlock.Severity.SIGN_UP_BLOCK, null, null, OWN_ADDRESS);

        from("203.0.113.1", get("/")).andExpect(status().isOk());
        from("203.0.113.1", get("/login")).andExpect(status().isOk());
        from("203.0.113.1", withToken(get("/api/v1/accounts/verify_credentials"), token(ADMIN, "read")))
                .andExpect(status().isOk());
    }

    // Helpers

    /**
     * IDs made in the same millisecond sort in a random order.
     */
    private static void waitForTheNextMillisecond() {
        var start = System.currentTimeMillis();
        while (System.currentTimeMillis() <= start) {
            Thread.onSpinWait();
        }
    }

    private ResultActions create(String body) throws Exception {
        return mockMvc.perform(withToken(post(PATH), write()).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions update(IpBlock block, String body) throws Exception {
        return mockMvc.perform(withToken(put(PATH + "/" + block.id()), write())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private ResultActions from(String address, MockHttpServletRequestBuilder request) throws Exception {
        return mockMvc.perform(request.with(sent -> {
            sent.setRemoteAddr(address);
            return sent;
        }));
    }

    private String read() throws Exception {
        return token(ADMIN, "admin:read:ip_blocks");
    }

    private String write() throws Exception {
        return token(ADMIN, "admin:write:ip_blocks");
    }

    private static MockHttpServletRequestBuilder withToken(MockHttpServletRequestBuilder request, String token) {
        return request.header("Authorization", "Bearer " + token);
    }

    private void ensureAccount(String username) throws Exception {
        if (actors.findLocalByUsername(username).isEmpty()) {
            mockMvc.perform(post("/signup").with(csrf())
                            .param("invite", TestAccounts.invite(jdbc))
                            .param("username", username)
                            .param("password", PASSWORD)
                            .param("confirmPassword", PASSWORD))
                    .andExpect(status().is3xxRedirection());
        }
    }

    private MockHttpSession logIn(String username) throws Exception {
        return TestOAuth.logIn(mockMvc, username, PASSWORD);
    }

    private String token(String username, String scope) throws Exception {
        var cached = TOKENS.get(username + " " + scope);
        if (cached != null) {
            return cached;
        }
        var token = TestOAuth.userToken(mockMvc, username, PASSWORD, scope);
        TOKENS.put(username + " " + scope, token);
        return token;
    }
}
