package dev.biribiri.elysium;

import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.moderation.CanonicalEmailBlocks;
import dev.biribiri.elysium.moderation.EmailDomainBlocks;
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

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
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
 * The admin APIs and pages for blocks on email domains and addresses. What blocks do to sign-ups is tested in
 * {@code EmailBlockSignUpIntegrationTests}.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = {
        "elysium.instance.base-url=https://emailblocks.example",
        "elysium.jobs.worker-enabled=false"
})
@AutoConfigureMockMvc
class EmailBlocksIntegrationTests {

    private static final String DOMAINS = "/api/v1/admin/email_domain_blocks";
    private static final String ADDRESSES = "/api/v1/admin/canonical_email_blocks";
    private static final String DOMAIN_PAGE = "/admin/email-domain-blocks";
    private static final String ADDRESS_PAGE = "/admin/email-blocks";
    private static final String PASSWORD = "correct horse battery staple";
    private static final String ADMIN = "emailadmin";
    private static final String USER = "emailuser";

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
    private EmailDomainBlocks domains;
    @Autowired
    private CanonicalEmailBlocks addresses;

    @BeforeEach
    void setUp() throws Exception {
        jdbc.sql("DELETE FROM email_domain_block").update();
        jdbc.sql("DELETE FROM canonical_email_block").update();
        TestAccounts.makeSureAnAccountExists(actors);
        ensureAccount(ADMIN);
        ensureAccount(USER);
        TestAccounts.makeAdmin(jdbc, actors.findLocalByUsername(ADMIN).orElseThrow().id());
    }

    // Domains, through the API

    @Test
    void blocksADomainFromAFormOrJson() throws Exception {
        mockMvc.perform(withToken(post(DOMAINS), write())
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("domain", "Mail.Example")
                        .param("allow_with_approval", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").isString())
                .andExpect(jsonPath("$.domain").value("mail.example"))
                .andExpect(jsonPath("$.allow_with_approval").value(true))
                .andExpect(jsonPath("$.created_at").isString())
                .andExpect(jsonPath("$.history", hasSize(0)));
        send(DOMAINS, "{\"domain\": \"other.example\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.allow_with_approval").value(false));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{}",
            "{\"domain\": \"\"}",
            "{\"domain\": \"com\"}",
            "{\"domain\": \"alice@mail.example\"}",
            "{\"domain\": \"192.0.2.1\"}",
            "{\"domain\": \"TAKEN.example\"}",
    })
    void refusesInvalidOrBlockedDomains(String body) throws Exception {
        domains.create("taken.example", false);
        send(DOMAINS, body).andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.error").isString());
        assertThat(count("email_domain_block")).isOne();
    }

    @Test
    void readsPagesAndDeletesDomainBlocks() throws Exception {
        var first = domains.create("one.example", false).id();
        waitForTheNextMillisecond();
        var second = domains.create("two.example", false).id();
        readsPagesAndDeletes(DOMAINS, first.toString(), second.toString());
        assertThat(domains.find(second)).isPresent();
    }

    // Addresses, through the API

    @Test
    void blocksAnAddressOrAHash() throws Exception {
        var hash = "ab".repeat(32);
        mockMvc.perform(withToken(post(ADDRESSES), write())
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("canonical_email_hash", hash))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.canonical_email_hash").value(hash));
        send(ADDRESSES, "{\"email\": \"a.lice+1@mail.example\", \"canonical_email_hash\": \"%s\"}".formatted(hash))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").isString());

        assertThat(addresses.matching("alice@mail.example")).isPresent();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{}",
            "{\"email\": \"alice\"}",
            "{\"canonical_email_hash\": \"abc\"}",
            "{\"email\": \"T.aken@mail.example\"}",
    })
    void refusesInvalidOrBlockedAddresses(String body) throws Exception {
        addresses.create("taken@mail.example");
        send(ADDRESSES, body).andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.error").isString());
        assertThat(count("canonical_email_block")).isOne();
    }

    @Test
    void testsWhetherAnAddressIsBlocked() throws Exception {
        var block = addresses.create("alice@mail.example");

        mockMvc.perform(withToken(post(ADDRESSES + "/test"), read())
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("email", "Al.ice+x@mail.example"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value(block.id().toString()));
        mockMvc.perform(withToken(post(ADDRESSES + "/test"), read())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\": \"bob@mail.example\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));
        mockMvc.perform(withToken(post(ADDRESSES + "/test"), read())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isUnprocessableContent());
    }

    @Test
    void readsPagesAndDeletesAddressBlocks() throws Exception {
        var first = addresses.create("one@mail.example").id();
        waitForTheNextMillisecond();
        var second = addresses.create("two@mail.example").id();
        readsPagesAndDeletes(ADDRESSES, first.toString(), second.toString());
        assertThat(addresses.find(second)).isPresent();
    }

    @ParameterizedTest
    @ValueSource(strings = {DOMAINS, ADDRESSES})
    void needsAnAdminsTokenWithTheRightScope(String path) throws Exception {
        var body = "{\"domain\": \"mail.example\", \"email\": \"alice@mail.example\"}";
        mockMvc.perform(get(path)).andExpect(status().isUnauthorized());
        mockMvc.perform(withToken(get(path), write())).andExpect(status().isForbidden());
        mockMvc.perform(withToken(post(path), read()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        mockMvc.perform(withToken(get(path), token(USER, "admin:read read"))).andExpect(status().isForbidden());
        mockMvc.perform(withToken(get(path), token(ADMIN, "admin:read"))).andExpect(status().isOk());
        assertThat(count("email_domain_block") + count("canonical_email_block")).isZero();
    }

    // The pages

    @Test
    void blocksAndUnblocksADomainOnThePage() throws Exception {
        var session = logIn(ADMIN);

        mockMvc.perform(post(DOMAIN_PAGE).session(session).with(csrf())
                        .param("domain", "mail.example").param("action", "approve"))
                .andExpect(redirectedUrl(DOMAIN_PAGE));
        mockMvc.perform(get(DOMAIN_PAGE).session(session))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("<strong>mail.example</strong>")))
                .andExpect(content().string(containsString("<span>Approve sign-ups first</span>")));
        mockMvc.perform(post(DOMAIN_PAGE).session(session).with(csrf())
                        .param("domain", "no domain").param("action", "approve"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(content().string(containsString("Enter only a domain")))
                .andExpect(content().string(containsString("value=\"no domain\"")))
                .andExpect(content().string(containsString("value=\"approve\" selected")));

        var id = jdbc.sql("SELECT id::text FROM email_domain_block").query(String.class).single();
        mockMvc.perform(post(DOMAIN_PAGE + "/" + id + "/delete").session(session).with(csrf()))
                .andExpect(redirectedUrl(DOMAIN_PAGE));
        assertThat(count("email_domain_block")).isZero();
    }

    @Test
    void blocksFindsAndUnblocksAnAddressOnThePage() throws Exception {
        var session = logIn(ADMIN);
        mockMvc.perform(post(ADDRESS_PAGE).session(session).with(csrf()).param("email", "alice@mail.example"))
                .andExpect(redirectedUrl(ADDRESS_PAGE));
        var block = addresses.matching("alice@mail.example").orElseThrow();
        var user = actors.findLocalByUsername(USER).orElseThrow();
        addresses.createForSuspended(user.id(), "user@mail.example");

        mockMvc.perform(get(ADDRESS_PAGE).session(session))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(block.emailHash())))
                .andExpect(content().string(containsString("From the suspended account @" + USER)))
                .andExpect(content().string(not(containsString("alice@mail.example"))));
        find(session, "A.lice@mail.example")
                .andExpect(content().string(containsString(block.emailHash())))
                .andExpect(content().string(not(containsString("From the suspended account"))));
        find(session, "bob@mail.example").andExpect(content().string(containsString("That address isn&#39;t blocked.")));
        mockMvc.perform(post(ADDRESS_PAGE).session(session).with(csrf()).param("email", "alice@mail.example"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(content().string(containsString("That address is already blocked.")));

        mockMvc.perform(post(ADDRESS_PAGE + "/" + block.id() + "/delete").session(session).with(csrf()))
                .andExpect(redirectedUrl(ADDRESS_PAGE));
        assertThat(addresses.find(block.id())).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {DOMAIN_PAGE, ADDRESS_PAGE})
    void onlyAdminsCanUseThePages(String page) throws Exception {
        var session = logIn(USER);
        mockMvc.perform(get(page).session(session)).andExpect(status().isForbidden());
        mockMvc.perform(post(page).session(session).with(csrf())
                        .param("domain", "mail.example").param("email", "alice@mail.example"))
                .andExpect(status().isForbidden());
        assertThat(count("email_domain_block") + count("canonical_email_block")).isZero();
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

    private void readsPagesAndDeletes(String path, String first, String second) throws Exception {
        mockMvc.perform(withToken(get(path + "/" + first), read()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(first));
        mockMvc.perform(withToken(get(path).param("limit", "1"), read()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value(second))
                .andExpect(header().string("Link", containsString("max_id=" + second)));
        mockMvc.perform(withToken(get(path).param("max_id", second), read()))
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value(first));
        mockMvc.perform(withToken(delete(path + "/" + first), write()))
                .andExpect(status().isOk())
                .andExpect(content().json("{}"));
        mockMvc.perform(withToken(delete(path + "/" + first), write())).andExpect(status().isNotFound());
        mockMvc.perform(withToken(get(path + "/" + first), read())).andExpect(status().isNotFound());
    }

    private ResultActions find(MockHttpSession session, String email) throws Exception {
        return mockMvc.perform(post(ADDRESS_PAGE + "/find").session(session).with(csrf()).param("email", email))
                .andExpect(status().isOk());
    }

    private ResultActions send(String path, String body) throws Exception {
        return mockMvc.perform(withToken(post(path), write()).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private int count(String table) {
        return jdbc.sql("SELECT count(*) FROM " + table).query(Integer.class).single();
    }

    private String read() throws Exception {
        return token(ADMIN, "admin:read:email_domain_blocks admin:read:canonical_email_blocks");
    }

    private String write() throws Exception {
        return token(ADMIN, "admin:write:email_domain_blocks admin:write:canonical_email_blocks");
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
