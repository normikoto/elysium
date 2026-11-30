package dev.biribiri.elysium.federation.resolve;

import dev.biribiri.elysium.TestcontainersConfiguration;
import dev.biribiri.elysium.actor.Actor;
import dev.biribiri.elysium.actor.RemoteActorResolver;
import dev.biribiri.elysium.content.RemoteUrlResolver;
import dev.biribiri.elysium.federation.http.FederationHttpClient;
import dev.biribiri.elysium.federation.inbound.RemoteActors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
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
