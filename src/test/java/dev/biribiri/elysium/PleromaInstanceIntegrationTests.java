package dev.biribiri.elysium;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasItems;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * What pleroma-fe and akkoma-fe read from {@code GET /api/v1/instance} when they start, and the server's languages and
 * status page.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = {
        "elysium.instance.base-url=https://pleroma-instance.example",
        "elysium.jobs.worker-enabled=false",
        // The blank entry shows that blanks are dropped rather than sent as a language.
        "elysium.instance.languages=de, ,en",
        "elysium.instance.status-page-url=https://status.example/social"
})
@AutoConfigureMockMvc
class PleromaInstanceIntegrationTests {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void theInstanceHasPleromasMetadata() throws Exception {
        mockMvc.perform(get("/api/v1/instance"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pleroma.vapid_public_key").isString())
                .andExpect(jsonPath("$.pleroma.stats.mau").isNumber())
                // Sign-ups are closed by default, so nobody signs up without an invite and confirms an address.
                .andExpect(jsonPath("$.pleroma.metadata.account_activation_required").value(false))
                .andExpect(jsonPath("$.pleroma.metadata.features").value(hasItems("polls", "editing", "quote_posting",
                        "pleroma:bookmark_folders", "pleroma:block_expiration")))
                .andExpect(jsonPath("$.pleroma.metadata.federation.enabled").value(true))
                .andExpect(jsonPath("$.pleroma.metadata.fields_limits.max_fields")
                        .value(jsonValue("$.configuration.accounts.max_profile_fields")))
                .andExpect(jsonPath("$.pleroma.metadata.fields_limits.name_length").value(255))
                .andExpect(jsonPath("$.pleroma.metadata.fields_limits.value_length").value(255))
                .andExpect(jsonPath("$.pleroma.metadata.post_formats")
                        .value(jsonValue("$.configuration.statuses.supported_mime_types")));
    }

    @Test
    void theLanguagesAreTheSetting() throws Exception {
        mockMvc.perform(get("/api/v1/instance"))
                .andExpect(jsonPath("$.languages").value(contains("de", "en")));
        mockMvc.perform(get("/api/v2/instance"))
                .andExpect(jsonPath("$.languages").value(contains("de", "en")));
    }

    @Test
    void theStatusPageIsTheSetting() throws Exception {
        mockMvc.perform(get("/api/v2/instance"))
                .andExpect(jsonPath("$.configuration.urls.status").value("https://status.example/social"))
                .andExpect(jsonPath("$.configuration.urls.streaming").value("wss://pleroma-instance.example"));
    }

    private Object jsonValue(String path) throws Exception {
        return JsonPath.read(
                mockMvc.perform(get("/api/v1/instance")).andReturn().getResponse().getContentAsString(), path);
    }
}
