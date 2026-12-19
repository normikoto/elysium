package dev.biribiri.elysium;

import dev.biribiri.elysium.actor.Actor;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.actor.ProfileChange;
import dev.biribiri.elysium.actor.ProfileService;
import dev.biribiri.elysium.auth.Permission;
import dev.biribiri.elysium.auth.Role;
import dev.biribiri.elysium.auth.TokenPrincipal;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.RequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.opaqueToken;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Admins deciding what may trend, through the API and the admin page, when review isn't required.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = "elysium.instance.base-url=https://admintrends.elysium.example")
@AutoConfigureMockMvc
class AdminTrendsIntegrationTests {

    private static final String ADMIN_API = "/api/v1/admin/trends/";
    private static final String PUBLIC_API = "/api/v1/trends/";
    private static final String PAGE = "/admin/trends";
    private static final String PASSWORD = "correct horse battery staple";
    private static final String ADMIN = "trendsadmin";
    private static final String USER = "trendsuser";
    private static final String LINK = "https://news.example/story";
    private static Instant started;

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcClient jdbc;
    @Autowired
    private ActorService actors;
    @Autowired
    private ProfileService profiles;
    @Autowired
    private JsonMapper json;

    private Actor alice;
    private Actor bob;
    private Actor carol;

    @BeforeAll
    static void rememberTheStart() {
        started = Instant.now();
    }

    @BeforeEach
    void setUp() throws Exception {
        TestEvents.awaitHandled(jdbc, started);
        jdbc.sql("DELETE FROM status").update();
        jdbc.sql("DELETE FROM tag_trend_review").update();
        jdbc.sql("DELETE FROM link_trend_review").update();
        TestAccounts.makeSureAnAccountExists(actors);
        ensureAccount(ADMIN);
        ensureAccount(USER);
        TestAccounts.makeAdmin(jdbc, actors.findLocalByUsername(ADMIN).orElseThrow().id());
        alice = local("admintrendalice");
        bob = local("admintrendbob");
        carol = local("admintrendcarol");
    }

    // The API

    @Test
    void rejectingATagHidesItFromTrendsAndApprovingBringsItBack() throws Exception {
        create(alice, "#Cats #Birds");
        create(bob, "#Cats #Birds");

        mvc.perform(post(ADMIN_API + "tags/Cats/reject").with(admin("admin:write")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("cats"))
                .andExpect(jsonPath("$.name").value("cats"))
                .andExpect(jsonPath("$.url").value("https://admintrends.elysium.example/tags/cats"))
                .andExpect(jsonPath("$.history[0].uses").value("2"))
                .andExpect(jsonPath("$.trendable").value(false))
                .andExpect(jsonPath("$.usable").value(true))
                .andExpect(jsonPath("$.requires_review").value(false));
        mvc.perform(get(PUBLIC_API + "tags")).andExpect(jsonPath("$[*].name", contains("birds")));
        mvc.perform(get(ADMIN_API + "tags").with(admin("admin:read")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id", contains("birds", "cats")))
                .andExpect(jsonPath("$[0].trendable").value(true))
                .andExpect(jsonPath("$[1].trendable").value(false))
                .andExpect(jsonPath("$[1].following").doesNotHaveJsonPath());

        mvc.perform(post(ADMIN_API + "tags/cats/approve").with(admin("admin:write")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.trendable").value(true));
        mvc.perform(get(PUBLIC_API + "tags")).andExpect(jsonPath("$[*].name", contains("birds", "cats")));
    }

    @Test
    void reviewsLinksByTheirId() throws Exception {
        create(alice, "Read " + LINK);
        create(bob, "Also " + LINK);
        var id = linkId(LINK);

        mvc.perform(get(ADMIN_API + "links").with(admin("admin:read")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].url").value(LINK))
                .andExpect(jsonPath("$[0].id").value(id))
                .andExpect(jsonPath("$[0].trendable").value(true))
                .andExpect(jsonPath("$[0].requires_review").value(false))
                .andExpect(jsonPath("$[0].history[0].accounts").value("2"));
        mvc.perform(post(ADMIN_API + "links/" + id + "/reject").with(admin("admin:write")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.url").value(LINK))
                .andExpect(jsonPath("$.trendable").value(false));
        mvc.perform(get(PUBLIC_API + "links")).andExpect(jsonPath("$", empty()));
        mvc.perform(post(ADMIN_API + "links/" + id + "/approve").with(admin("admin:write")))
                .andExpect(status().isOk());
        mvc.perform(get(PUBLIC_API + "links")).andExpect(jsonPath("$[*].url", contains(LINK)));

        mvc.perform(post(ADMIN_API + "links/" + linkId("HTTPS://News.example/story") + "/reject")
                        .with(admin("admin:write")))
                .andExpect(status().isNotFound());
        mvc.perform(post(ADMIN_API + "links/" + linkId("ftp://news.example/") + "/reject").with(admin("admin:write")))
                .andExpect(status().isNotFound());
        mvc.perform(post(ADMIN_API + "links/not*base64/reject").with(admin("admin:write")))
                .andExpect(status().isNotFound());
    }

    @Test
    void reviewsStatuses() throws Exception {
        var top = trendingStatus("Popular");

        mvc.perform(get(ADMIN_API + "statuses").with(admin("admin:read")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id", contains(top)))
                .andExpect(jsonPath("$[0].content").value(containsString("Popular")))
                .andExpect(jsonPath("$[0].trendable").value(true))
                .andExpect(jsonPath("$[0].requires_review").value(false));
        mvc.perform(post(ADMIN_API + "statuses/" + top + "/reject").with(admin("admin:write")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(top))
                .andExpect(jsonPath("$.trendable").value(false));
        mvc.perform(get(PUBLIC_API + "statuses")).andExpect(jsonPath("$", empty()));
        mvc.perform(get(ADMIN_API + "statuses").with(admin("admin:read")))
                .andExpect(jsonPath("$[0].trendable").value(false));
        mvc.perform(post(ADMIN_API + "statuses/" + top + "/approve").with(admin("admin:write")))
                .andExpect(status().isOk());
        mvc.perform(get(PUBLIC_API + "statuses")).andExpect(jsonPath("$[*].id", contains(top)));
    }

    @Test
    void onlyPublicOriginalStatusesCanBeReviewed() throws Exception {
        var followersOnly = create(post("/api/v1/statuses").with(token(alice, "write:statuses"))
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .param("status", "Secret").param("visibility", "private"));

        for (var id : new String[]{followersOnly, UUID.randomUUID().toString(), "not-an-id"}) {
            mvc.perform(post(ADMIN_API + "statuses/" + id + "/approve").with(admin("admin:write")))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error").value("Record not found"));
        }
        mvc.perform(post(ADMIN_API + "tags/{id}/approve", "no tag").with(admin("admin:write")))
                .andExpect(status().isNotFound());
    }

    @Test
    void pagesByOffset() throws Exception {
        create(alice, "#One #Two");
        create(bob, "#One #Two");

        mvc.perform(get(ADMIN_API + "tags").param("limit", "1").with(admin("admin:read")))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.LINK,
                        "<https://admintrends.elysium.example/api/v1/admin/trends/tags?limit=1&offset=1>; rel=\"next\""));
        mvc.perform(get(ADMIN_API + "tags").param("offset", "many").with(admin("admin:read")))
                .andExpect(status().isUnprocessableContent());
    }

    @Test
    void needsTheBroadAdminScopes() throws Exception {
        mvc.perform(get(ADMIN_API + "tags").with(admin("admin:read:reports"))).andExpect(status().isForbidden());
        mvc.perform(get(ADMIN_API + "tags").with(admin("read"))).andExpect(status().isForbidden());
        mvc.perform(post(ADMIN_API + "tags/cats/reject").with(admin("admin:read"))).andExpect(status().isForbidden());
        mvc.perform(get(ADMIN_API + "tags")).andExpect(status().isUnauthorized());
    }

    @Test
    void regularUsersCanNotUseTheApi() throws Exception {
        var token = TestOAuth.userToken(mvc, USER, PASSWORD, "admin:read admin:write read");

        mvc.perform(get(ADMIN_API + "tags").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    // The admin page

    @Test
    void approvesAndRejectsOnThePage() throws Exception {
        create(alice, "#Cats " + LINK);
        create(bob, "#Cats " + LINK);
        var top = trendingStatus("Popular on the page");
        var session = logIn(ADMIN);

        mvc.perform(get(PAGE).session(session))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("#cats")))
                .andExpect(content().string(containsString(LINK)))
                .andExpect(content().string(containsString("Popular on the page")))
                .andExpect(content().string(containsString("Not reviewed")))
                .andExpect(content().string(not(containsString("Rejected"))));

        mvc.perform(post(PAGE + "/tags/cats/reject").session(session).with(csrf()))
                .andExpect(redirectedUrl(PAGE));
        mvc.perform(post(PAGE + "/links/" + linkId(LINK) + "/reject").session(session).with(csrf()))
                .andExpect(redirectedUrl(PAGE));
        mvc.perform(post(PAGE + "/statuses/" + top + "/reject").session(session).with(csrf()))
                .andExpect(redirectedUrl(PAGE));
        mvc.perform(get(PUBLIC_API + "tags")).andExpect(jsonPath("$", empty()));
        mvc.perform(get(PUBLIC_API + "links")).andExpect(jsonPath("$", empty()));
        mvc.perform(get(PUBLIC_API + "statuses")).andExpect(jsonPath("$", empty()));
        mvc.perform(get(PAGE).session(session))
                .andExpect(content().string(containsString("Rejected")))
                .andExpect(content().string(not(containsString("Not reviewed"))));

        mvc.perform(post(PAGE + "/tags/cats/approve").session(session).with(csrf()))
                .andExpect(redirectedUrl(PAGE));
        mvc.perform(get(PUBLIC_API + "tags")).andExpect(jsonPath("$[*].name", contains("cats")));

        mvc.perform(post(PAGE + "/tags/cats/maybe").session(session).with(csrf()))
                .andExpect(status().isNotFound());
        mvc.perform(post(PAGE + "/statuses/not-an-id/approve").session(session).with(csrf()))
                .andExpect(redirectedUrl(PAGE));
    }

    @Test
    void pagesThroughWhatRanksAndComesBackToThePageAfterADecision() throws Exception {
        // Ties rank by name, so the 21st tag is the last.
        var text = IntStream.rangeClosed(1, 21).mapToObj("#tag%02d"::formatted)
                .collect(Collectors.joining(" "));
        create(alice, text);
        create(bob, text);
        var session = logIn(ADMIN);

        mvc.perform(get(PAGE).session(session))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("#tag01")))
                .andExpect(content().string(not(containsString("#tag21"))))
                .andExpect(content().string(containsString("Next page")))
                .andExpect(content().string(not(containsString("Previous page"))));
        mvc.perform(get(PAGE).param("page", "1").session(session))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("#tag21")))
                .andExpect(content().string(not(containsString("#tag01"))))
                .andExpect(content().string(containsString("Previous page")))
                .andExpect(content().string(not(containsString("Next page"))));

        mvc.perform(post(PAGE + "/tags/tag21/reject").param("page", "1").session(session).with(csrf()))
                .andExpect(redirectedUrl(PAGE + "?page=1"));
        mvc.perform(get(ADMIN_API + "tags").param("offset", "20").with(admin("admin:read")))
                .andExpect(jsonPath("$[0].id").value("tag21"))
                .andExpect(jsonPath("$[0].trendable").value(false));
    }

    @Test
    void thePageNeedsACsrfToken() throws Exception {
        create(alice, "#Cats");
        create(bob, "#Cats");

        mvc.perform(post(PAGE + "/tags/cats/reject").session(logIn(ADMIN))).andExpect(status().isForbidden());
        mvc.perform(get(PUBLIC_API + "tags")).andExpect(jsonPath("$[*].name", contains("cats")));
    }

    @Test
    void regularUsersCanNotUseThePage() throws Exception {
        var session = logIn(USER);

        mvc.perform(get(PAGE).session(session)).andExpect(status().isForbidden());
        mvc.perform(post(PAGE + "/tags/cats/reject").session(session).with(csrf())).andExpect(status().isForbidden());
    }

    @Test
    void anonymousVisitorsAreSentToLogIn() throws Exception {
        mvc.perform(get(PAGE).accept(MediaType.TEXT_HTML)).andExpect(status().is3xxRedirection());
    }

    private String trendingStatus(String text) throws Exception {
        profiles.update(alice.id(), ProfileChange.NONE.withDiscoverable(true));
        var id = create(alice, text);
        for (var actor : new Actor[]{bob, carol}) {
            mvc.perform(post("/api/v1/statuses/" + id + "/favourite").with(token(actor, "write:favourites")))
                    .andExpect(status().isOk());
        }
        return id;
    }

    private String create(Actor actor, String text) throws Exception {
        return create(post("/api/v1/statuses").with(token(actor, "write:statuses"))
                .contentType(MediaType.APPLICATION_FORM_URLENCODED).param("status", text));
    }

    private String create(RequestBuilder request) throws Exception {
        var response = mvc.perform(request).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return json.readTree(response).get("id").asString();
    }

    private static String linkId(String url) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(url.getBytes(StandardCharsets.UTF_8));
    }

    private RequestPostProcessor admin(String scope) {
        return token(actors.findLocalByUsername(ADMIN).orElseThrow(), scope, Role.ADMIN.permissions());
    }

    private static RequestPostProcessor token(Actor actor, String scope) {
        return token(actor, scope, Set.of());
    }

    private static RequestPostProcessor token(Actor actor, String scope, Set<Permission> permissions) {
        var now = Instant.now();
        return opaqueToken().principal(new TokenPrincipal("admin-trends-test", Optional.of(actor.id()),
                Set.of(scope), now, now.plusSeconds(3600), "admin-trends-test", permissions));
    }

    private Actor local(String name) {
        return actors.findLocalByUsername(name).orElseGet(() -> actors.createLocalIfAbsent(name, actor -> {}).orElseThrow());
    }

    private void ensureAccount(String username) throws Exception {
        if (actors.findLocalByUsername(username).isEmpty()) {
            mvc.perform(post("/signup").with(csrf())
                            .param("invite", TestAccounts.invite(jdbc))
                            .param("username", username)
                            .param("password", PASSWORD)
                            .param("confirmPassword", PASSWORD))
                    .andExpect(status().is3xxRedirection());
        }
    }

    private MockHttpSession logIn(String username) throws Exception {
        return TestOAuth.logIn(mvc, username, PASSWORD);
    }
}
