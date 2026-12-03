package dev.biribiri.elysium;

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

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = {
        "elysium.domain-blocks.publish=true",
        "elysium.jobs.worker-enabled=false"
})
@AutoConfigureMockMvc
class InstanceDomainBlocksIntegrationTests {

    private static final String PATH = "/api/v1/instance/domain_blocks";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private DomainBlocks blocks;

    @Test
    void listsSuspensionsAndLimitsPubliclyWithoutPrivateDetailsWhenEnabled() throws Exception {
        mockMvc.perform(get(PATH))
                .andExpect(status().isOk())
                .andExpect(content().json("[]"));

        blocks.create("suspended.example", "Private reason");
        blocks.create("another.example", null);
        blocks.create("limited.example", DomainBlock.Severity.NOOP, true, "Private reason");
        blocks.create("quiet.example", DomainBlock.Severity.SILENCE, false, "Private reason");

        mockMvc.perform(get(PATH))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(content().json("""
                        [
                          {
                            "domain": "another.example",
                            "digest": "b2357c7df331a4ba33d64f6c8838ea9a71b40dfb50c5242bb091fb049a086a3c",
                            "severity": "suspend",
                            "comment": null
                          },
                          {
                            "domain": "quiet.example",
                            "digest": "1d6b37a1ad7482ea767226cfc0a0e19648a762986839cd37e12e8e8ec8cb3b99",
                            "severity": "silence",
                            "comment": null
                          },
                          {
                            "domain": "suspended.example",
                            "digest": "e59c8bb674a866f5bcfcef1406937ef735c1ac2f6b9af6dac4069e8aaeb00ca6",
                            "severity": "suspend",
                            "comment": null
                          }
                        ]
                        """, JsonCompareMode.STRICT));
    }
}
