package dev.biribiri.elysium.federation.web;

import dev.biribiri.elysium.TestcontainersConfiguration;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.federation.vocab.Multikey;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.net.URI;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Actor documents only list the ML-DSA-44 key with {@code elysium.federation.ml-dsa-proofs}, since Fedify can't read an
 * actor document with a key type it doesn't know. {@code DiscoveryIntegrationTests} checks the documents without it.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = {
        "elysium.instance.base-url=https://mldsa-keys.example",
        "elysium.federation.ml-dsa-proofs=true"
})
@AutoConfigureMockMvc
class MlDsaKeysIntegrationTests {

    private static final MediaType ACTIVITY_JSON = MediaType.parseMediaType("application/activity+json");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ActorService actors;

    @Test
    void anAccountsDocumentListsBothKeys() throws Exception {
        var actor = actors.findAnyLocalByUsername("mldsaalice")
                .orElseGet(() -> actors.createLocalIfAbsent("mldsaalice", created -> {
                }).orElseThrow());
        var keys = actors.findProofPublicKeys(actor).orElseThrow();

        mockMvc.perform(get("/users/mldsaalice").accept(ACTIVITY_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.assertionMethod.length()").value(2))
                .andExpect(jsonPath("$.assertionMethod[0].id").value(actor.uri() + "#ed25519-key"))
                .andExpect(jsonPath("$.assertionMethod[1].id").value(actor.uri() + "#mldsa44-key"))
                .andExpect(jsonPath("$.assertionMethod[1].type").value("Multikey"))
                .andExpect(jsonPath("$.assertionMethod[1].controller").value(actor.uri().toString()))
                .andExpect(jsonPath("$.assertionMethod[1].publicKeyMultibase").value(mlDsaMultibase(keys.mlDsa44Pem())));
    }

    @Test
    void theInstanceActorsDocumentListsBothKeys() throws Exception {
        var instance = actors.instanceActor();

        mockMvc.perform(get("/actor").accept(ACTIVITY_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.assertionMethod.length()").value(2))
                .andExpect(jsonPath("$.assertionMethod[1].id").value(instance.uri() + "#mldsa44-key"))
                .andExpect(jsonPath("$.assertionMethod[1].publicKeyMultibase")
                        .value(mlDsaMultibase(instance.proofPublicKeys().mlDsa44Pem())));
    }

    /**
     * {@code MultikeyTests} checks the encoding itself.
     */
    private static String mlDsaMultibase(String publicKeyPem) {
        return Multikey.mlDsa44("unused", URI.create("https://elysium.example/unused"), publicKeyPem).publicKeyMultibase();
    }
}
