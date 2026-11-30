package dev.biribiri.elysium;

import com.jayway.jsonpath.JsonPath;
import dev.biribiri.elysium.actor.ActorService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = {
        "elysium.instance.base-url=https://description.example",
        "elysium.jobs.worker-enabled=false"
})
@AutoConfigureMockMvc
class InstanceDescriptionIntegrationTests {

    private static final String PAGE = "/admin/description";
    private static final String API = "/api/v1/instance/extended_description";
    private static final String INSTANCE_V1 = "/api/v1/instance";
    private static final String INSTANCE_V2 = "/api/v2/instance";
    private static final String HOME_DESCRIPTION = "id=\"instance-description\"";
    private static final String PASSWORD = "correct horse battery staple";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcClient jdbc;
    @Autowired
    private ActorService actors;

    @Test
    void adminsCanPublishEditAndClearThePublicDescription() throws Exception {
        mockMvc.perform(get(API))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").value(""))
                .andExpect(jsonPath("$.updated_at").value(nullValue()));
        expectPlainTextDescription("");
        mockMvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString(HOME_DESCRIPTION))));

        signUp("descriptionadmin");
        TestAccounts.makeAdmin(jdbc, actors.findLocalByUsername("descriptionadmin").orElseThrow().id());
        var admin = TestOAuth.logIn(mockMvc, "descriptionadmin", PASSWORD);
        mockMvc.perform(get("/admin").session(admin))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("href=\"" + PAGE + "\"")));

        var source = "Welcome to **our server**.\n\n<script>alert(1)</script>";
        mockMvc.perform(post(PAGE).session(admin).with(csrf()).param("text", source))
                .andExpect(redirectedUrl(PAGE));
        mockMvc.perform(get(PAGE).session(admin))
                .andExpect(status().isOk())
                .andExpect(model().attribute("text", source))
                .andExpect(content().string(not(containsString("<script>alert(1)</script>"))));
        var publishedAt = Instant.parse(JsonPath.read(mockMvc.perform(get(API))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").value(containsString("<strong>our server</strong>")))
                .andExpect(jsonPath("$.content").value(not(containsString("<script"))))
                .andReturn().getResponse().getContentAsString(), "$.updated_at"));
        mockMvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(HOME_DESCRIPTION)))
                .andExpect(content().string(containsString("<strong>our server</strong>")))
                .andExpect(content().string(not(containsString("<script>alert(1)</script>"))));
        mockMvc.perform(get(INSTANCE_V2))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.description").value(startsWith("Welcome to our server.")));

        var edited = "New **description**\n\n- News & updates\n- [Guides](https://guide.example)";
        mockMvc.perform(post(PAGE).session(admin).with(csrf()).param("text", edited))
                .andExpect(redirectedUrl(PAGE));
        var editedAt = Instant.parse(JsonPath.read(mockMvc.perform(get(API))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").value(containsString("<p>New <strong>description</strong></p>")))
                .andReturn().getResponse().getContentAsString(), "$.updated_at"));
        assertThat(editedAt).isAfter(publishedAt);
        mockMvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("<p>New <strong>description</strong></p>")))
                .andExpect(content().string(not(containsString("<strong>our server</strong>"))));
        expectPlainTextDescription("New description News & updates Guides");

        mockMvc.perform(post(PAGE).session(admin).with(csrf()).param("text", ""))
                .andExpect(redirectedUrl(PAGE));
        mockMvc.perform(get(API))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").value(""))
                .andExpect(jsonPath("$.updated_at").isString());
        expectPlainTextDescription("");
        mockMvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString(HOME_DESCRIPTION))));
    }

    @Test
    void savingRequiresAnAdminSessionAndCsrf() throws Exception {
        signUp("descriptionuser");
        var session = TestOAuth.logIn(mockMvc, "descriptionuser", PASSWORD);
        mockMvc.perform(get(PAGE).session(session)).andExpect(status().isForbidden());
        mockMvc.perform(post(PAGE).session(session).with(csrf()).param("text", "Unauthorized"))
                .andExpect(status().isForbidden());

        TestAccounts.makeAdmin(jdbc, actors.findLocalByUsername("descriptionuser").orElseThrow().id());
        mockMvc.perform(post(PAGE).session(session).param("text", "Missing token"))
                .andExpect(status().isForbidden());
    }

    private void expectPlainTextDescription(String expected) throws Exception {
        mockMvc.perform(get(INSTANCE_V1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.short_description").value(expected))
                .andExpect(jsonPath("$.description").value(""));
        mockMvc.perform(get(INSTANCE_V2))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.description").value(expected));
    }

    private void signUp(String username) throws Exception {
        TestAccounts.makeSureAnAccountExists(actors);
        mockMvc.perform(post("/signup").with(csrf())
                        .param("invite", TestAccounts.invite(jdbc))
                        .param("username", username)
                        .param("password", PASSWORD)
                        .param("confirmPassword", PASSWORD))
                .andExpect(status().is3xxRedirection());
    }
}
