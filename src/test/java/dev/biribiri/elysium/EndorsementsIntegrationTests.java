package dev.biribiri.elysium;

import dev.biribiri.elysium.actor.Actor;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.actor.EndorsementVisibility;
import dev.biribiri.elysium.actor.RemoteActorProfile;
import dev.biribiri.elysium.auth.TokenPrincipal;
import dev.biribiri.elysium.graph.FollowService;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.net.URI;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.opaqueToken;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = "elysium.instance.base-url=https://elysium.example")
@AutoConfigureMockMvc
class EndorsementsIntegrationTests {
    private static Instant started;

    private static final Set<String> SCOPES = Set.of("read:accounts", "write:accounts", "read:follows",
            "write:follows", "write:blocks");

    @Autowired
    private MockMvc mvc;
    @Autowired
    private ActorService actors;
    @Autowired
    private FollowService follows;
    @Autowired
    private JdbcClient jdbc;
    private Actor alice;
    private Actor bob;
    private Actor carol;

    @BeforeEach
    void setUp() {
        settled();
        jdbc.sql("DELETE FROM follow").update();
        jdbc.sql("DELETE FROM account_block").update();
        jdbc.sql("UPDATE actor SET suspended_at = NULL").update();
        alice = local("enalice");
        bob = local("enbob");
        carol = local("encarol");
        actors.setHidesCollections(alice.id(), false);
        actors.setEndorsementVisibility(alice.id(), EndorsementVisibility.SAME_AS_FOLLOWS);
    }

    @Test
    void endorsesAnAccountTheUserFollows() throws Exception {
        follow(alice, bob);

        endorse(alice, bob, "endorse").andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(bob.id().toString()))
                .andExpect(jsonPath("$.endorsed").value(true));
        endorse(alice, bob, "endorse").andExpect(status().isOk()).andExpect(jsonPath("$.endorsed").value(true));

        mvc.perform(get("/api/v1/accounts/relationships").param("id[]", bob.id().toString()).with(user(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].endorsed").value(true));
        mvc.perform(get("/api/v1/endorsements").with(user(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value(bob.id().toString()));
        mvc.perform(get("/api/v1/endorsements").with(user(bob)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));
        assertThat(endorsementCount()).isOne();
    }

    @Test
    void theOldAndNewNamesAreTheSame() throws Exception {
        follow(alice, bob);

        endorse(alice, bob, "pin").andExpect(status().isOk()).andExpect(jsonPath("$.endorsed").value(true));
        endorse(alice, bob, "unendorse").andExpect(status().isOk()).andExpect(jsonPath("$.endorsed").value(false));
        endorse(alice, bob, "endorse").andExpect(status().isOk());
        endorse(alice, bob, "unpin").andExpect(status().isOk()).andExpect(jsonPath("$.endorsed").value(false));

        assertThat(endorsementCount()).isZero();
    }

    @Test
    void needsAnAcceptedFollow() throws Exception {
        endorse(alice, bob, "endorse").andExpect(status().isUnprocessableContent());
        endorse(alice, alice, "pin").andExpect(status().isUnprocessableContent());
        follow(bob, alice);
        endorse(alice, bob, "endorse").andExpect(status().isUnprocessableContent());

        var remote = remote();
        follow(alice, remote);
        mvc.perform(get("/api/v1/accounts/relationships").param("id[]", remote.id().toString()).with(user(alice)))
                .andExpect(jsonPath("$[0].requested").value(true));
        endorse(alice, remote, "endorse").andExpect(status().isUnprocessableContent());

        assertThat(endorsementCount()).isZero();
    }

    @Test
    void refusesSuspendedAndUnknownAccounts() throws Exception {
        follow(alice, bob);
        suspend(bob);

        endorse(alice, bob, "endorse").andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/accounts/" + UUID.randomUUID() + "/endorse").with(user(alice)))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/accounts/not-an-id/pin").with(user(alice)))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/accounts/" + UUID.randomUUID() + "/unendorse").with(user(alice)))
                .andExpect(status().isNotFound());
    }

    @Test
    void unendorsesASuspendedAccountAndLeavesItOutOfTheList() throws Exception {
        follow(alice, bob);
        follow(alice, carol);
        endorse(alice, bob, "endorse").andExpect(status().isOk());
        endorse(alice, carol, "endorse").andExpect(status().isOk());
        suspend(bob);

        mvc.perform(get("/api/v1/endorsements").with(user(alice)))
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value(carol.id().toString()));
        endorse(alice, bob, "unendorse").andExpect(status().isOk()).andExpect(jsonPath("$.endorsed").value(false));
        assertThat(endorsementCount()).isOne();
    }

    @Test
    void endsWithTheFollow() throws Exception {
        follow(alice, bob);
        follow(alice, carol);
        endorse(alice, bob, "endorse").andExpect(status().isOk());
        endorse(alice, carol, "endorse").andExpect(status().isOk());

        mvc.perform(post("/api/v1/accounts/" + bob.id() + "/unfollow").with(user(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.endorsed").value(false));
        mvc.perform(post("/api/v1/accounts/" + alice.id() + "/block").with(user(carol)))
                .andExpect(status().isOk());
        settled();

        assertThat(endorsementCount()).isZero();
        follow(alice, bob);
        mvc.perform(get("/api/v1/accounts/relationships").param("id[]", bob.id().toString()).with(user(alice)))
                .andExpect(jsonPath("$[0].following").value(true))
                .andExpect(jsonPath("$[0].endorsed").value(false));
    }

    @Test
    void pagesNewestFirst() throws Exception {
        var dave = local("endave");
        for (var target : new Actor[]{bob, carol, dave}) {
            follow(alice, target);
            endorse(alice, target, "endorse").andExpect(status().isOk());
        }

        var response = mvc.perform(get("/api/v1/endorsements").param("limit", "2").with(user(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].id").value(dave.id().toString()))
                .andExpect(jsonPath("$[1].id").value(carol.id().toString()))
                .andExpect(header().string("Link", containsString("rel=\"next\"")))
                .andReturn().getResponse();
        var next = requireNonNull(response.getHeader("Link"))
                .replaceAll(".*<https://elysium.example([^>]*)>; rel=\"next\".*", "$1");
        var prev = requireNonNull(response.getHeader("Link"))
                .replaceAll(".*<https://elysium.example([^>]*)>; rel=\"prev\".*", "$1");

        mvc.perform(get(next).with(user(alice)))
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value(bob.id().toString()));
        mvc.perform(get(prev).with(user(alice)))
                .andExpect(jsonPath("$", hasSize(0)));
        mvc.perform(get("/api/v1/endorsements").param("max_id", "nope").with(user(alice)))
                .andExpect(status().isUnprocessableContent());
    }

    @Test
    void anyoneCanListAnAccountsEndorsements() throws Exception {
        for (var target : new Actor[]{bob, carol}) {
            follow(alice, target);
            endorse(alice, target, "endorse").andExpect(status().isOk());
        }
        var path = "/api/v1/accounts/" + alice.id() + "/endorsements";

        var link = requireNonNull(mvc.perform(get(path).param("limit", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value(carol.id().toString()))
                .andExpect(header().string("Link", containsString("https://elysium.example" + path + "?")))
                .andReturn().getResponse().getHeader("Link"));
        mvc.perform(get(link.replaceAll(".*<https://elysium.example([^>]*)>; rel=\"next\".*", "$1")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value(bob.id().toString()));

        mvc.perform(get(path).with(user(bob))).andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(2)));
        mvc.perform(get(path).with(token(null, SCOPES))).andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(2)));
        mvc.perform(get(path).with(token(bob.id(), Set.of("write")))).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/accounts/" + bob.id() + "/endorsements").with(user(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));
        mvc.perform(get(path).param("max_id", "nope")).andExpect(status().isUnprocessableContent());

        suspend(bob);
        mvc.perform(get(path)).andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value(carol.id().toString()));
    }

    @ParameterizedTest
    @CsvSource({
            "SAME_AS_FOLLOWS, false, true",
            "SAME_AS_FOLLOWS, true, false",
            "SHOW, true, true",
            "HIDE, false, false",
    })
    void theAccountChoosesWhoSeesItsEndorsements(
            EndorsementVisibility visibility, boolean hidesFollows, boolean shown) throws Exception {
        follow(alice, bob);
        endorse(alice, bob, "endorse").andExpect(status().isOk());
        actors.setHidesCollections(alice.id(), hidesFollows);
        actors.setEndorsementVisibility(alice.id(), visibility);
        var path = "/api/v1/accounts/" + alice.id() + "/endorsements";

        mvc.perform(get(path)).andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(shown ? 1 : 0)));
        mvc.perform(get(path).with(user(bob))).andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(shown ? 1 : 0)));
        mvc.perform(get(path).with(user(alice))).andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(1)));
        mvc.perform(get("/api/v1/endorsements").with(user(alice))).andExpect(jsonPath("$", hasSize(1)));
    }

    @Test
    void endorsementsMatchFollowsByDefault() {
        assertThat(actors.endorsementVisibility(local("endefault").id())).isEqualTo(EndorsementVisibility.SAME_AS_FOLLOWS);
    }

    @Test
    void listsNoEndorsementsForRemoteSuspendedOrUnknownAccounts() throws Exception {
        mvc.perform(get("/api/v1/accounts/" + remote().id() + "/endorsements"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));
        suspend(alice);
        mvc.perform(get("/api/v1/accounts/" + alice.id() + "/endorsements")).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/accounts/" + UUID.randomUUID() + "/endorsements")).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/accounts/not-an-id/endorsements").with(user(bob))).andExpect(status().isNotFound());
    }

    @Test
    void needsScopesAndAUser() throws Exception {
        follow(alice, bob);

        mvc.perform(post("/api/v1/accounts/" + bob.id() + "/endorse").with(token(alice.id(), Set.of("read"))))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/accounts/" + bob.id() + "/pin").with(token(alice.id(), Set.of("read"))))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/endorsements").with(token(alice.id(), Set.of("write"))))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/accounts/" + bob.id() + "/endorse").with(token(null, SCOPES)))
                .andExpect(status().isUnprocessableContent());
        mvc.perform(get("/api/v1/endorsements").with(token(null, SCOPES)))
                .andExpect(status().isUnprocessableContent());
    }

    private ResultActions endorse(Actor actor, Actor target, String action) throws Exception {
        return mvc.perform(post("/api/v1/accounts/" + target.id() + "/" + action).with(user(actor)));
    }

    private void follow(Actor follower, Actor followed) {
        follows.follow(follower, followed);
        settled();
    }

    private void suspend(Actor actor) {
        jdbc.sql("UPDATE actor SET suspended_at = now() WHERE id = :id").param("id", actor.id()).update();
    }

    private long endorsementCount() {
        return jdbc.sql("SELECT count(*) FROM account_endorsement").query(Long.class).single();
    }

    private Actor local(String name) {
        return actors.findLocalByUsername(name).orElseGet(() -> actors.createLocalIfAbsent(name, actor -> {}).orElseThrow());
    }

    private Actor remote() {
        var domain = "remote.endorsements.example";
        var uri = URI.create("https://" + domain + "/users/" + UUID.randomUUID());
        return actors.upsertRemote(new RemoteActorProfile(uri, "remote", domain, URI.create(uri + "/inbox"), null, null, null));
    }

    private static RequestPostProcessor user(Actor actor) {
        return token(actor.id(), SCOPES);
    }

    private static RequestPostProcessor token(@Nullable UUID actor, Set<String> scopes) {
        return opaqueToken().principal(new TokenPrincipal("test", Optional.ofNullable(actor), scopes,
                Instant.now(), Instant.now().plusSeconds(3600), "test", Set.of()));
    }

    @BeforeAll
    static void rememberTheStart() {
        started = Instant.now();
    }

    private void settled() {
        TestEvents.awaitHandled(jdbc, started);
    }
}
