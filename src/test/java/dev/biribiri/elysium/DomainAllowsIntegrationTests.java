package dev.biribiri.elysium;

import com.jayway.jsonpath.JsonPath;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.actor.RemoteActorProfile;
import dev.biribiri.elysium.moderation.DomainAllows;
import dev.biribiri.elysium.moderation.DomainBlocks;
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
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.net.URI;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The admin API and page for domain allows, and what allowlist mode changes outside {@code federation}'s own tests. What
 * it removes is tested in {@code AllowlistCleanupIntegrationTests}.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = {
        "elysium.instance.base-url=https://allows.example",
        "elysium.jobs.worker-enabled=false"
})
@AutoConfigureMockMvc
class DomainAllowsIntegrationTests {

    private static final String PATH = "/api/v1/admin/domain_allows";
    private static final String PAGE = "/admin/domain-allows";
    private static final String PASSWORD = "correct horse battery staple";
    private static final String ADMIN = "allowsadmin";
    private static final String USER = "allowsuser";
    private static final String ACTIVITY_JSON = "application/activity+json";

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
    private DomainAllows allows;
    @Autowired
    private DomainBlocks blocks;

    @BeforeEach
    void setUp() throws Exception {
        allows.setEnabled(false);
        jdbc.sql("DELETE FROM domain_allow").update();
        jdbc.sql("DELETE FROM domain_block").update();
        TestAccounts.makeSureAnAccountExists(actors);
        ensureAccount(ADMIN);
        ensureAccount(USER);
        TestAccounts.makeAdmin(jdbc, actors.findLocalByUsername(ADMIN).orElseThrow().id());
    }

    @AfterEach
    void turnTheModeOff() {
        allows.setEnabled(false);
    }

    // The API

    @Test
    void createsFromAFormOrJson() throws Exception {
        var domain = newDomain();

        mockMvc.perform(withToken(post(PATH), write())
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("domain", domain.toUpperCase()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").isString())
                .andExpect(jsonPath("$.domain").value(domain))
                .andExpect(jsonPath("$.created_at").isString());
        create(newDomain()).andExpect(status().isOk());

        assertThat(count()).isEqualTo(2);
    }

    @Test
    void allowingADomainAgainReturnsItsAllow() throws Exception {
        var domain = newDomain();
        var id = id(create(domain));

        create(domain).andExpect(status().isOk()).andExpect(jsonPath("$.id").value(id));

        assertThat(count()).isOne();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "*.spam.example", "spam.example:443", "https://spam.example/", "192.0.2.1", "com"})
    void refusesDomainsThatCannotBeAllowed(String domain) throws Exception {
        create(domain).andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.error").isString());
        assertThat(count()).isZero();
    }

    @Test
    void readsPagesAndDeletesAllows() throws Exception {
        var first = id(create(newDomain()));
        var second = id(create(newDomain()));

        mockMvc.perform(withToken(get(PATH + "/" + first), read()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(first));
        mockMvc.perform(withToken(get(PATH).param("limit", "1"), read()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value(second))
                .andExpect(header().string("Link", containsString("max_id=" + second)));

        mockMvc.perform(withToken(delete(PATH + "/" + first), write()))
                .andExpect(status().isOk())
                .andExpect(content().json("{}"));
        mockMvc.perform(withToken(get(PATH + "/" + first), read())).andExpect(status().isNotFound());
        mockMvc.perform(withToken(delete(PATH + "/" + first), write())).andExpect(status().isNotFound());
        assertThat(count()).isOne();
    }

    @Test
    void needsAnAdminsTokenWithTheRightScope() throws Exception {
        mockMvc.perform(get(PATH)).andExpect(status().isUnauthorized());
        mockMvc.perform(withToken(get(PATH), write())).andExpect(status().isForbidden());
        mockMvc.perform(withToken(post(PATH), read())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"domain\":\"" + newDomain() + "\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(withToken(get(PATH), token(USER, "admin:read:domain_allows read")))
                .andExpect(status().isForbidden());
        mockMvc.perform(withToken(get(PATH), token(ADMIN, "admin:read"))).andExpect(status().isOk());
        assertThat(count()).isZero();
    }

    // The page

    @Test
    void addsAndRemovesAnAllowOnThePage() throws Exception {
        var session = logIn(ADMIN);
        var domain = newDomain();

        mockMvc.perform(post(PAGE).session(session).with(csrf()).param("domain", domain))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl(PAGE));
        mockMvc.perform(get(PAGE).session(session))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(domain)))
                .andExpect(content().string(containsString("Allowlist mode is off.")));

        var id = jdbc.sql("SELECT id FROM domain_allow WHERE domain = :domain")
                .param("domain", domain).query(UUID.class).single();
        mockMvc.perform(post(PAGE + "/" + id + "/delete").session(session).with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl(PAGE));
        assertThat(count()).isZero();
    }

    @Test
    void showsWhyAnAllowWasRefusedOnThePage() throws Exception {
        mockMvc.perform(post(PAGE).session(logIn(ADMIN)).with(csrf()).param("domain", "*.spam.example"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(content().string(containsString("Enter only a domain")));
    }

    @Test
    void turnsTheModeOnAndOffOnThePage() throws Exception {
        var session = logIn(ADMIN);

        mockMvc.perform(post(PAGE + "/mode").session(session).with(csrf()).param("enabled", "on"))
                .andExpect(status().is3xxRedirection());
        assertThat(allows.enabled()).isTrue();
        mockMvc.perform(get(PAGE).session(session))
                .andExpect(content().string(containsString("Allowlist mode is on.")));

        mockMvc.perform(post(PAGE + "/mode").session(session).with(csrf()).param("enabled", "off"))
                .andExpect(status().is3xxRedirection());
        assertThat(allows.enabled()).isFalse();
    }

    @Test
    void onlyAdminsCanUseThePage() throws Exception {
        var session = logIn(USER);

        mockMvc.perform(get(PAGE).session(session)).andExpect(status().isForbidden());
        mockMvc.perform(post(PAGE + "/mode").session(session).with(csrf()).param("enabled", "on"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post(PAGE + "/mode").session(logIn(ADMIN)).param("enabled", "on"))
                .andExpect(status().isForbidden());
        assertThat(allows.enabled()).isFalse();
    }

    // What the mode changes

    @Test
    void peersOnlyListAllowedServersWhileTheModeIsOn() throws Exception {
        addRemoteActor("friend", "social.friends.example");
        addRemoteActor("stranger", "strangers.example");
        allows.create("friends.example");

        mockMvc.perform(get("/api/v1/instance/peers"))
                .andExpect(content().json("""
                        ["social.friends.example", "strangers.example"]
                        """, JsonCompareMode.STRICT));

        allows.setEnabled(true);

        mockMvc.perform(get("/api/v1/instance/peers"))
                .andExpect(content().json("""
                        ["social.friends.example"]
                        """, JsonCompareMode.STRICT));
        assertThat(blocks.isBlocked("strangers.example")).isTrue();
        assertThat(blocks.isBlocked("social.friends.example")).isFalse();
    }

    @Test
    void theModeNeedsSignedFetches() throws Exception {
        var path = "/users/" + ADMIN + "/followers";
        mockMvc.perform(get(path).accept(ACTIVITY_JSON)).andExpect(status().isOk());

        allows.setEnabled(true);

        mockMvc.perform(get(path).accept(ACTIVITY_JSON)).andExpect(status().isUnauthorized());
    }

    // Helpers

    private ResultActions create(String domain) throws Exception {
        return mockMvc.perform(withToken(post(PATH), write())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"domain\":\"" + domain + "\"}"));
    }

    private void addRemoteActor(String username, String domain) {
        var uri = URI.create("https://" + domain + "/users/" + username);
        actors.upsertRemote(new RemoteActorProfile(uri, username, domain, URI.create(uri + "/inbox"), null, null, null));
    }

    private static String id(ResultActions created) throws Exception {
        return JsonPath.read(created.andReturn().getResponse().getContentAsString(), "$.id");
    }

    private static String newDomain() {
        return "a" + UUID.randomUUID().toString().replace("-", "") + ".example";
    }

    private long count() {
        return jdbc.sql("SELECT count(*) FROM domain_allow").query(Long.class).single();
    }

    private String read() throws Exception {
        return token(ADMIN, "admin:read:domain_allows");
    }

    private String write() throws Exception {
        return token(ADMIN, "admin:write:domain_allows");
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
