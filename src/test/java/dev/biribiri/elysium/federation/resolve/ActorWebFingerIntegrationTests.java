package dev.biribiri.elysium.federation.resolve;

import dev.biribiri.elysium.TestcontainersConfiguration;
import dev.biribiri.elysium.actor.Actor;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.actor.RemoteActorResolver;
import dev.biribiri.elysium.content.RemoteUrlResolver;
import dev.biribiri.elysium.federation.http.FederationHttpClient;
import dev.biribiri.elysium.federation.inbound.RemoteActors;
import dev.biribiri.elysium.graph.AccountDomainBlockService;
import dev.biribiri.elysium.graph.FollowService;
import dev.biribiri.elysium.moderation.DomainBlocks;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class ActorWebFingerIntegrationTests {

    @Autowired
    private RemoteActorResolver accounts;
    @Autowired
    private RemoteUrlResolver urls;
    @Autowired
    private RemoteActors remoteActors;
    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ActorService actorService;
    @Autowired
    private DomainBlocks blocks;
    @Autowired
    private AccountDomainBlockService domainBlocks;
    @Autowired
    private FollowService follows;
    @Autowired
    private JdbcClient jdbc;
    @MockitoBean
    private FederationHttpClient http;

    @Test
    void discoversAnAddressByActorIdThenFindsTheStoredActorByAddress() throws Exception {
        var actor = URI.create("https://social.remote.test/users/1");
        var address = "alice@accounts.remote.test";
        var lookup = "/.well-known/webfinger?resource=acct:" + address;
        var redirected = "https://social.remote.test" + lookup;
        serveActor(actor, "\"preferredUsername\":\"alice-internal\",\"webfinger\":\"acct:" + address + "\"");
        serve(URI.create("https://accounts.remote.test" + lookup),
                new FederationHttpClient.Response(302, null, null, new byte[0], redirected));
        serveWebFinger(URI.create(redirected), actor.toString());

        var found = (RemoteUrlResolver.Found.Account) urls.resolveUrl(UUID.randomUUID(), actor).orElseThrow();
        assertThat(found.actor().domain()).isEqualTo("social.remote.test");
        assertThat(found.actor().address()).isEqualTo(address);

        clearInvocations(http);
        mockMvc.perform(get("/api/v1/accounts/lookup").param("acct", "ALICE@Accounts.Remote.Test"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(found.actor().id().toString()))
                .andExpect(jsonPath("$.username").value("alice-internal"))
                .andExpect(jsonPath("$.acct").value(address));
        assertThat(accounts.resolveAcct(UUID.randomUUID(), "alice", "accounts.remote.test"))
                .map(Actor::id).contains(found.actor().id());
        verifyNoInteractions(http);
    }

    @Test
    void resolvesAnAddressWhenTheActorHasNoPreferredUsername() throws IOException {
        var actor = URI.create("https://social.remote.test/users/2");
        var address = "bob@accounts.remote.test";
        serveActor(actor, "\"webfinger\":\"" + address + "\"");
        serveWebFinger(URI.create("https://accounts.remote.test/.well-known/webfinger?resource=acct:" + address), actor.toString());

        var found = accounts.resolveAcct(UUID.randomUUID(), "bob", "accounts.remote.test").orElseThrow();
        assertThat(found.uri()).isEqualTo(actor);
        assertThat(found.username()).isEqualTo("bob");
        assertThat(found.webfinger()).isEqualTo(address);
    }

    @Test
    void dropsAnAddressWhenWebFingerNoLongerLinksToTheExactActorId() throws IOException {
        var actor = URI.create("https://social.remote.test/users/3");
        var address = "carol@accounts.remote.test";
        var lookup = URI.create("https://accounts.remote.test/.well-known/webfinger?resource=acct:" + address);
        serveActor(actor, "\"preferredUsername\":\"carol\",\"webfinger\":\"" + address + "\"");
        serveWebFinger(lookup, actor.toString());
        assertThat(remoteActors.fetchOrRefresh(actor).address()).isEqualTo(address);

        // URI equality ignores case in the host, but the FEP requires the self link to match verbatim.
        serveWebFinger(lookup, "https://SOCIAL.remote.test/users/3");
        assertThat(remoteActors.refresh(actor)).map(Actor::address).contains("carol@social.remote.test");
        assertThat(accounts.findStored("carol", "accounts.remote.test")).isEmpty();
    }

    @Test
    void keepsAConfirmedAddressWhileWebFingerIsDown() throws IOException {
        var actor = URI.create("https://social.remote.test/users/4");
        var address = "dan@accounts.remote.test";
        var lookup = webFingerFor(address);
        serveActor(actor, "\"webfinger\":\"" + address + "\"");
        serve(lookup, new FederationHttpClient.Response(503, null, null, new byte[0], null));
        // With no username of its own and nothing confirmed yet, it's worth trying again rather than refusing.
        assertThatThrownBy(() -> remoteActors.fetchOrRefresh(actor)).isInstanceOf(UncheckedIOException.class);

        serveWebFinger(lookup, actor.toString());
        remoteActors.fetchOrRefresh(actor);
        serve(lookup, new FederationHttpClient.Response(503, null, null, new byte[0], null));

        assertThat(remoteActors.refresh(actor)).map(Actor::address).contains(address);
    }

    @Test
    void movesAnAddressToItsNewHolder() throws IOException {
        var old = URI.create("https://social.remote.test/users/5");
        var current = URI.create("https://social.remote.test/users/6");
        var address = "erin@accounts.remote.test";
        var lookup = webFingerFor(address);
        serveActor(old, "\"preferredUsername\":\"erin-old\",\"webfinger\":\"" + address + "\"");
        serveWebFinger(lookup, old.toString());
        remoteActors.fetchOrRefresh(old);

        serveActor(current, "\"preferredUsername\":\"erin-new\",\"webfinger\":\"" + address + "\"");
        serveWebFinger(lookup, current.toString());
        // The old actor's own server doesn't give it the address either.
        serve(webFingerFor("erin-old@social.remote.test"),
                new FederationHttpClient.Response(404, null, null, new byte[0], null));

        assertThat(accounts.resolveAcctFresh(UUID.randomUUID(), "erin", "accounts.remote.test", URI.create("https://local.test/a")))
                .map(Actor::uri).contains(current);
        assertThat(accounts.findStored("erin", "accounts.remote.test")).map(Actor::uri).contains(current);
        assertThat(actorService.findByUri(old)).map(Actor::address).contains("erin-old@social.remote.test");
    }

    @Test
    void doesntFollowARedirectToABlockedServer() throws IOException {
        var actor = URI.create("https://social.remote.test/users/7");
        var address = "fay@accounts.remote.test";
        var target = URI.create("https://blocked.remote.test/.well-known/webfinger?resource=acct:" + address);
        blocks.create("blocked.remote.test", null);
        serveActor(actor, "\"preferredUsername\":\"fay\",\"webfinger\":\"" + address + "\"");
        serve(webFingerFor(address), new FederationHttpClient.Response(302, null, null, new byte[0], target.toString()));
        serveWebFinger(target, actor.toString());

        assertThat(remoteActors.fetchOrRefresh(actor).webfinger()).isNull();
        verify(http, never()).get(eq(target), anyString(), any());
    }

    @Test
    void matchesTheAddressInSearchesAndPersonalDomainBlocks() throws IOException {
        var actor = URI.create("https://social.remote.test/users/8");
        var address = "gil@handles.remote.test";
        serveActor(actor, "\"preferredUsername\":\"u8\",\"webfinger\":\"" + address + "\"");
        serveWebFinger(webFingerFor(address), actor.toString());
        var stored = remoteActors.fetchOrRefresh(actor);
        var viewer = actorService.createLocalIfAbsent("gilsviewer", _ -> {}).orElseThrow().id();

        assertThat(actorService.findActiveByUsernamePrefix("gi", 10, 0)).extracting(Actor::id).contains(stored.id());
        domainBlocks.block(viewer, "handles.remote.test");
        assertThat(follows.relationships(viewer, List.of(stored.id())).getFirst().domainBlocking()).isTrue();
    }

    @Test
    void anAdminBlockOnTheAddressDomainCoversTheActorWhoseServerCannotDropTheAddress() throws IOException {
        var actor = URI.create("https://social.remote.test/users/" + UUID.randomUUID());
        var handles = "h" + UUID.randomUUID() + ".remote.test";
        var address = "hal@" + handles;
        serveActor(actor, "\"preferredUsername\":\"hal\",\"webfinger\":\"" + address + "\"");
        serveWebFinger(webFingerFor(address), actor.toString());
        var stored = remoteActors.fetchOrRefresh(actor);
        var block = blocks.create(handles, null);
        try {
            assertThat(blocks.isBlocked(actor.getHost())).isFalse();
            assertThat(blocks.isBlocked(stored)).isTrue();
            assertThat(blocks.isActorBlocked(actor)).isTrue();

            serveActor(actor, "\"preferredUsername\":\"hal\"");
            jdbc.sql("UPDATE actor SET updated_at = now() - interval '30 days' WHERE uri = :uri")
                    .param("uri", actor.toString())
                    .update();
            assertThat(remoteActors.fetchOrRefresh(actor).webfinger()).isEqualTo(address);
            assertThat(remoteActors.refresh(actor)).isEmpty();
            assertThat(actorService.findByUri(actor).orElseThrow().webfinger()).isEqualTo(address);
        } finally {
            blocks.delete(block.id());
        }
    }

    private static URI webFingerFor(String address) {
        var domain = address.substring(address.indexOf('@') + 1);
        return URI.create("https://" + domain + "/.well-known/webfinger?resource=acct:" + address);
    }

    private void serveActor(URI actor, String extra) throws IOException {
        serve(actor, response("application/activity+json", """
                {"id":"%s","type":"Person","inbox":"%s/inbox",%s}
                """.formatted(actor, actor, extra)));
    }

    private void serveWebFinger(URI uri, String href) throws IOException {
        serve(uri, response("application/jrd+json", """
                {"links":[{"rel":"self","type":"application/activity+json","href":"%s"}]}
                """.formatted(href)));
    }

    private void serve(URI uri, FederationHttpClient.Response response) throws IOException {
        when(http.get(eq(uri), anyString(), any())).thenReturn(response);
    }

    private static FederationHttpClient.Response response(String type, String body) {
        return new FederationHttpClient.Response(200, type, null, body.getBytes(StandardCharsets.UTF_8), null);
    }
}
