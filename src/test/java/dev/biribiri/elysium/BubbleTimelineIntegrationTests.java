package dev.biribiri.elysium;

import com.jayway.jsonpath.JsonPath;
import dev.biribiri.elysium.actor.Actor;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.actor.RemoteActorProfile;
import dev.biribiri.elysium.actor.RemoteProfile;
import dev.biribiri.elysium.auth.TokenPrincipal;
import dev.biribiri.elysium.content.BoostService;
import dev.biribiri.elysium.content.NewStatus;
import dev.biribiri.elysium.content.RemoteStatus;
import dev.biribiri.elysium.content.RemoteStatuses;
import dev.biribiri.elysium.content.StatusService;
import dev.biribiri.elysium.content.Visibility;
import dev.biribiri.elysium.graph.BlockService;
import dev.biribiri.elysium.graph.MuteService;
import dev.biribiri.elysium.moderation.BubbleDomain;
import dev.biribiri.elysium.moderation.BubbleDomains;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasItem;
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
 * Akkoma's bubble timeline, the admin page that chooses its servers, and how clients find out about it.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = {
        "elysium.instance.base-url=https://elysium.example",
        "elysium.instance.account-domain=accounts.example",
        "elysium.jobs.worker-enabled=false"
})
@AutoConfigureMockMvc
class BubbleTimelineIntegrationTests {

    private static final String TIMELINE = "/api/v1/timelines/bubble";
    private static final String PAGE = "/admin/bubble";
    private static final String PASSWORD = "correct horse battery staple";
    private static final String ADMIN = "bubbleadmin";
    private static final String USER = "bubbleuser";

    private static Instant started;

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcClient jdbc;
    @Autowired
    private ActorService actors;
    @Autowired
    private StatusService statuses;
    @Autowired
    private RemoteStatuses remoteStatuses;
    @Autowired
    private BoostService boosts;
    @Autowired
    private BlockService blocks;
    @Autowired
    private MuteService mutes;
    @Autowired
    private BubbleDomains bubble;
    private Actor alice;
    private Actor bob;

    @BeforeAll
    static void rememberTheStart() {
        started = Instant.now();
    }

    @BeforeEach
    void setUp() {
        TestEvents.awaitHandled(jdbc, started);
        jdbc.sql("DELETE FROM status").update();
        jdbc.sql("DELETE FROM bubble_domain").update();
        jdbc.sql("DELETE FROM account_block").update();
        jdbc.sql("DELETE FROM account_mute").update();
        jdbc.sql("UPDATE actor SET limited_at = NULL").update();
        alice = local("bubblealice");
        bob = local("bubblebob");
    }

    // The timeline

    @Test
    void listsThisServersStatusesAndThoseFromTheBubble() throws Exception {
        bubble.add("Friends.example");
        var here = publish(alice, "here", Visibility.PUBLIC, null);
        var friend = publish(remote("friends.example", null));
        publish(remote("strangers.example", null));
        var withPort = publish(remote("friends.example:8443", null));

        expect(get(TIMELINE), withPort, friend, here);
        expect(get(TIMELINE).with(user(alice)), withPort, friend, here);
    }

    @Test
    void onlyListsThisServersStatusesWithoutABubble() throws Exception {
        var here = publish(alice, "here", Visibility.PUBLIC, null);
        publish(remote("strangers.example", null));

        expect(get(TIMELINE), here);
    }

    @Test
    void aDomainDoesNotIncludeItsSubdomainsOrParents() throws Exception {
        bubble.add("social.friends.example");
        var listed = publish(remote("social.friends.example", null));
        var parent = publish(remote("friends.example", null));
        var subdomain = publish(remote("new.social.friends.example", null));
        publish(remote("antisocial.friends.example", null));

        expect(get(TIMELINE), listed);

        bubble.add("friends.example");
        expect(get(TIMELINE), parent, listed);

        bubble.add("new.social.friends.example");
        expect(get(TIMELINE), subdomain, parent, listed);
    }

    @Test
    void matchesTheDomainInAnAccountsAddress() throws Exception {
        bubble.add("friends.example");
        var addressed = publish(remote("social.friends.example", "Friends.example"));
        publish(remote("social.friends.example", "social.friends.example"));

        var withPort = publish(remote("social.friends.example", "friends.example:8443"));

        expect(get(TIMELINE), withPort, addressed);
    }

    @Test
    void leavesOutWhatThePublicTimelineDoes() throws Exception {
        bubble.add("friends.example");
        var friend = remote("friends.example", null);
        var shown = publish(friend);
        var thread = publish(alice, "replying to myself", Visibility.PUBLIC,
                publish(alice, "unlisted", Visibility.UNLISTED, null));
        publish(bob, "a reply", Visibility.PUBLIC, shown);
        publish(bob, "followers", Visibility.PRIVATE, null);
        boosts.reblog(shown, alice.id(), Visibility.PUBLIC).orElseThrow();
        var limited = remote("friends.example", null);
        publish(limited);
        actors.setLimited(limited.id(), true);

        expect(get(TIMELINE), thread, shown);
    }

    @Test
    void leavesOutAccountsTheViewerHasHidden() throws Exception {
        bubble.add("friends.example");
        var friend = remote("friends.example", null);
        var friends = publish(friend);
        var bobs = publish(bob, "from bob", Visibility.PUBLIC, null);
        var own = publish(alice, "mine", Visibility.PUBLIC, null);
        blocks.block(alice, bob);
        mutes.mute(alice.id(), friend.id(), true, Optional.empty());

        expect(get(TIMELINE).with(user(alice)), own);
        expect(get(TIMELINE), own, bobs, friends);
    }

    @Test
    void onlyAccountsHereSeeLocalOnlyStatuses() throws Exception {
        var id = statuses.create(alice.id(), new NewStatus("only here", null, null, Visibility.PUBLIC, false, null,
                List.of(), null, null, null, true)).id();

        expect(get(TIMELINE));
        expect(get(TIMELINE).with(user(bob)), id);
    }

    @Test
    void pagesThroughStatusesWithMedia() throws Exception {
        var older = publish(alice, "older", Visibility.PUBLIC, null);
        var newer = publish(alice, "newer", Visibility.PUBLIC, null);
        publish(alice, "no media", Visibility.PUBLIC, null);
        attachMedia(older);
        attachMedia(newer);

        mvc.perform(get(TIMELINE).param("only_media", "true").param("limit", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id").value(newer.toString()))
                .andExpect(header().string("Link", containsString(
                        "<https://elysium.example/api/v1/timelines/bubble?limit=1&only_media=true&max_id=" + newer)));
        expect(get(TIMELINE).param("only_media", "true").param("max_id", newer.toString()), older);
    }

    @Test
    void aTokenNeedsTheScope() throws Exception {
        mvc.perform(get(TIMELINE).with(token(alice.id(), Set.of("read:lists")))).andExpect(status().isForbidden());
    }

    // What clients read

    @Test
    void clientsFindTheBubbleOnceItHasServers() throws Exception {
        for (var path : List.of("/nodeinfo/2.0.json", "/nodeinfo/2.1")) {
            mvc.perform(get(path))
                    .andExpect(jsonPath("$.metadata.localBubbleInstances").value(empty()))
                    .andExpect(jsonPath("$.metadata.features").value(not(hasItem("bubble_timeline"))));
        }
        assertThat(instanceFeatures()).isEqualTo(nodeInfoFeatures());

        bubble.add("friends.example");
        bubble.add("allies.example");

        for (var path : List.of("/nodeinfo/2.0.json", "/nodeinfo/2.1")) {
            mvc.perform(get(path))
                    .andExpect(jsonPath("$.metadata.localBubbleInstances[0]").value("allies.example"))
                    .andExpect(jsonPath("$.metadata.localBubbleInstances[1]").value("friends.example"))
                    .andExpect(jsonPath("$.metadata.publicTimelineVisibility.bubble").value(true))
                    .andExpect(jsonPath("$.metadata.features").value(hasItem("bubble_timeline")));
        }
        assertThat(instanceFeatures()).isEqualTo(nodeInfoFeatures());
    }

    // The page

    @Test
    void addsAndRemovesAServerOnThePage() throws Exception {
        var session = logInAdmin();

        for (var domain : List.of("friends.example", "FRIENDS.example.")) {
            mvc.perform(post(PAGE).session(session).with(csrf()).param("domain", domain))
                    .andExpect(status().is3xxRedirection())
                    .andExpect(redirectedUrl(PAGE));
        }

        assertThat(bubble.list()).extracting(BubbleDomain::domain).containsExactly("friends.example");
        mvc.perform(get(PAGE).session(session))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("<strong>friends.example</strong>")));

        mvc.perform(post(PAGE + "/" + bubble.list().getFirst().id() + "/delete").session(session).with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl(PAGE));
        assertThat(bubble.list()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "*.friends.example", "friends.example:443", "https://friends.example/", "192.0.2.1", "com"})
    void refusesWhatIsNotADomain(String domain) throws Exception {
        mvc.perform(post(PAGE).session(logInAdmin()).with(csrf()).param("domain", domain))
                .andExpect(status().isUnprocessableContent())
                .andExpect(content().string(containsString("role=\"alert\"")));
        assertThat(bubble.list()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"elysium.example", "Accounts.example."})
    void refusesThisServersOwnDomain(String domain) throws Exception {
        mvc.perform(post(PAGE).session(logInAdmin()).with(csrf()).param("domain", domain))
                .andExpect(status().isUnprocessableContent())
                .andExpect(content().string(containsString("This server is always in its own bubble.")));
        assertThat(bubble.list()).isEmpty();
    }

    @Test
    void onlyAdminsCanUseThePage() throws Exception {
        var session = logIn(USER);

        mvc.perform(get(PAGE).session(session)).andExpect(status().isForbidden());
        mvc.perform(post(PAGE).session(session).with(csrf()).param("domain", "friends.example"))
                .andExpect(status().isForbidden());
        assertThat(bubble.list()).isEmpty();
    }

    // Helpers

    private void expect(MockHttpServletRequestBuilder request, UUID... ids) throws Exception {
        var body = mvc.perform(request).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<List<String>>read(body, "$[*].id"))
                .containsExactly(List.of(ids).stream().map(UUID::toString).toArray(String[]::new));
    }

    private UUID publish(Actor author, String text, Visibility visibility, @Nullable UUID inReplyTo) {
        return statuses.create(author.id(), new NewStatus(text, null, null, visibility, false, inReplyTo)).id();
    }

    private UUID publish(Actor remote) {
        return remoteStatuses.storeRemote(new RemoteStatus(
                        URI.create(remote.uri() + "/notes/" + UUID.randomUUID()), null, remote.id(), "<p>From afar</p>",
                        null, null, Visibility.PUBLIC, false, null, Instant.now(), null, Map.of(), Set.of()))
                .orElseThrow();
    }

    /**
     * @param addressDomain the domain in the account's verified address, or null if it has none
     */
    private Actor remote(String domain, @Nullable String addressDomain) {
        var name = "r" + UUID.randomUUID().toString().substring(0, 8);
        var uri = URI.create("https://" + domain + "/users/" + name);
        return actors.upsertRemote(new RemoteActorProfile(uri, name, domain, URI.create(uri + "/inbox"), null, null, null,
                null, null, null, RemoteProfile.EMPTY, addressDomain == null ? null : name + "@" + addressDomain));
    }

    private void attachMedia(UUID statusId) {
        jdbc.sql("""
                        INSERT INTO media_attachment (id, account_id, status_id, type, file_name, content_type)
                        VALUES (gen_random_uuid(), :author, :status, 'image', :file, 'image/png')
                        """)
                .param("author", alice.id())
                .param("status", statusId)
                .param("file", statusId + ".png")
                .update();
    }

    private List<String> instanceFeatures() throws Exception {
        return features("/api/v1/instance", "$.pleroma.metadata.features");
    }

    private List<String> nodeInfoFeatures() throws Exception {
        return features("/nodeinfo/2.0", "$.metadata.features");
    }

    private List<String> features(String path, String expression) throws Exception {
        return JsonPath.read(mvc.perform(get(path)).andReturn().getResponse().getContentAsString(), expression);
    }

    private Actor local(String name) {
        return actors.findLocalByUsername(name)
                .orElseGet(() -> actors.createLocalIfAbsent(name, _ -> {}).orElseThrow());
    }

    private static RequestPostProcessor user(Actor actor) {
        return token(actor.id(), Set.of("read:statuses"));
    }

    private static RequestPostProcessor token(UUID actor, Set<String> scopes) {
        return opaqueToken().principal(new TokenPrincipal("test", Optional.of(actor), scopes,
                Instant.now(), Instant.now().plusSeconds(3600), "test", Set.of()));
    }

    private MockHttpSession logInAdmin() throws Exception {
        var session = logIn(ADMIN);
        TestAccounts.makeAdmin(jdbc, actors.findLocalByUsername(ADMIN).orElseThrow().id());
        return session;
    }

    private MockHttpSession logIn(String username) throws Exception {
        if (actors.findLocalByUsername(username).isEmpty()) {
            mvc.perform(post("/signup").with(csrf())
                            .param("invite", TestAccounts.invite(jdbc))
                            .param("username", username)
                            .param("password", PASSWORD)
                            .param("confirmPassword", PASSWORD))
                    .andExpect(status().is3xxRedirection());
        }
        return TestOAuth.logIn(mvc, username, PASSWORD);
    }
}
