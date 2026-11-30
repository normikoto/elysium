package dev.biribiri.elysium;

import dev.biribiri.elysium.actor.Actor;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.actor.RemoteActorProfile;
import dev.biribiri.elysium.moderation.DomainBlock;
import dev.biribiri.elysium.moderation.DomainBlocks;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;

import java.net.URI;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = {
        "elysium.instance.base-url=https://peers.example",
        "elysium.jobs.worker-enabled=false"
})
@AutoConfigureMockMvc
class InstancePeersIntegrationTests {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ActorService actors;
    @Autowired
    private DomainBlocks blocks;

    @Test
    void listsDistinctPeerDomainsWithoutAuthentication() throws Exception {
        TestAccounts.makeSureAnAccountExists(actors);
        mockMvc.perform(get("/api/v1/instance/peers"))
                .andExpect(status().isOk())
                .andExpect(content().json("[]"));
        mockMvc.perform(get("/api/v1/instance"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stats.domain_count").value(0));

        addRemoteActor("first", "remote.example");
        addRemoteActor("second", "remote.example");
        addRemoteActor("third", "limited.example");
        addRemoteActor("fourth", "sub.suspended.example");
        actors.suspend(addRemoteActor("fifth", "suspended-account.example").id());
        actors.markRemoteDeleted(addRemoteActor("sixth", "deleted-account.example").id());
        actors.suspend(addRemoteActor("seventh", "remote.example").id());
        blocks.create("limited.example", DomainBlock.Severity.NOOP, true, null);
        blocks.create("suspended.example", null);

        mockMvc.perform(get("/api/v1/instance/peers"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(content().json("""
                        ["limited.example", "remote.example"]
                        """, JsonCompareMode.STRICT));
        mockMvc.perform(get("/api/v1/instance"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stats.domain_count").value(2));
    }

    private Actor addRemoteActor(String username, String domain) {
        var uri = URI.create("https://" + domain + "/users/" + username);
        return actors.upsertRemote(new RemoteActorProfile(uri, username, domain, URI.create(uri + "/inbox"), null, null, null));
    }
}
