package dev.biribiri.elysium;

import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.actor.RemoteActorProfile;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

import java.net.URI;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * What an admin who has turned off {@code elysium.peers.publish} gets.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = {
        "elysium.instance.base-url=https://unlisted-peers.example",
        "elysium.jobs.worker-enabled=false",
        "elysium.peers.publish=false"
})
@AutoConfigureMockMvc
class PeersNotPublishedIntegrationTests {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ActorService actors;

    @Test
    void hidesThePeersListButStillCountsThem() throws Exception {
        TestAccounts.makeSureAnAccountExists(actors);
        var uri = URI.create("https://remote.example/users/someone");
        actors.upsertRemote(new RemoteActorProfile(uri, "someone", "remote.example", URI.create(uri + "/inbox"), null, null,
                null));

        mockMvc.perform(get("/api/v1/instance/peers"))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/instance"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stats.domain_count").value(1));
    }
}
