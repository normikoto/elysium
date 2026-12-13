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
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = {
        "elysium.instance.base-url=https://description.example",
        "elysium.jobs.worker-enabled=false"
})
@AutoConfigureMockMvc
class InstanceDescriptionIntegrationTests {

    private static final String PAGE = "/admin/branding";
    private static final String API = "/api/v1/instance/extended_description";
    private static final String INSTANCE_V1 = "/api/v1/instance";
    private static final String INSTANCE_V2 = "/api/v2/instance";
    private static final String HOME_DESCRIPTION = "id=\"instance-description\"";
    private static final String PASSWORD = "correct horse battery staple";
    private static final String TIMESTAMP = "\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\.\\d{3}Z";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcClient jdbc;
    @Autowired
    private ActorService actors;

    @Test
    void adminsCanPublishEditAndClearThePublicDescription() throws Exception {
        var initialTimestamp = JsonPath.<String>read(mockMvc.perform(get(API))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").value(""))
                .andExpect(jsonPath("$.updated_at").value(matchesPattern(TIMESTAMP)))
                .andReturn().getResponse().getContentAsString(), "$.updated_at");
        expectInstanceDescriptions("", "");
        mockMvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString(HOME_DESCRIPTION))));

        signUp("descriptionadmin");
        TestAccounts.makeAdmin(jdbc, actors.findLocalByUsername("descriptionadmin").orElseThrow().id());
        var admin = TestOAuth.logIn(mockMvc, "descriptionadmin", PASSWORD);
        mockMvc.perform(get("/admin").session(admin))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("href=\"" + PAGE + "\"")));
        mockMvc.perform(get(API))
                .andExpect(jsonPath("$.updated_at").value(initialTimestamp));

        mockMvc.perform(get("/admin/description").session(admin)).andExpect(redirectedUrl(PAGE));
        var source = "\nWelcome to **our server**.\n\n<script>alert(1)</script>";
        mockMvc.perform(post(PAGE).session(admin).with(csrf())
                        .param("name", "").param("description", source))
                .andExpect(redirectedUrl(PAGE));
        mockMvc.perform(get(PAGE).session(admin))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("maxlength=\"5000\"")))
                .andExpect(content().string(containsString(">\n\nWelcome to **our server**.")))
                .andExpect(content().string(not(containsString("<script>alert(1)</script>"))));
        var publishedAt = JsonPath.<String>read(mockMvc.perform(get(API))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").value(containsString("<strong>our server</strong>")))
                .andExpect(jsonPath("$.content").value(not(containsString("<script"))))
                .andExpect(jsonPath("$.updated_at").value(matchesPattern(TIMESTAMP)))
                .andReturn().getResponse().getContentAsString(), "$.updated_at");
        mockMvc.perform(post(PAGE).session(admin).with(csrf())
                        .param("name", "New name").param("description", source.replace("\n", "\r\n")))
                .andExpect(redirectedUrl(PAGE));
        mockMvc.perform(get(API)).andExpect(jsonPath("$.updated_at").value(publishedAt));
        mockMvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(HOME_DESCRIPTION)))
                .andExpect(content().string(containsString("<strong>our server</strong>")))
                .andExpect(content().string(not(containsString("<script>alert(1)</script>"))));
        mockMvc.perform(get(INSTANCE_V2))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.description").value(startsWith("Welcome to our server.")));

        var edited = "New **description**\n\n- News & updates\n- [Guides](https://guide.example)";
        mockMvc.perform(post(PAGE).session(admin).with(csrf())
                        .param("name", "").param("description", edited))
                .andExpect(redirectedUrl(PAGE));
        var editedResponse = mockMvc.perform(get(API))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").value(containsString("<p>New <strong>description</strong></p>")))
                .andExpect(jsonPath("$.updated_at").value(matchesPattern(TIMESTAMP)))
                .andReturn().getResponse().getContentAsString();
        var editedAt = Instant.parse(JsonPath.read(editedResponse, "$.updated_at"));
        assertThat(editedAt).isAfter(Instant.parse(publishedAt));
        mockMvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("<p>New <strong>description</strong></p>")))
                .andExpect(content().string(not(containsString("<strong>our server</strong>"))));
        expectInstanceDescriptions("New description News & updates Guides", JsonPath.read(editedResponse, "$.content"));

        var excerpt = "x".repeat(198) + "😺";
        var paragraph = excerpt + "x".repeat(4999 - excerpt.length());
        mockMvc.perform(post(PAGE).session(admin).with(csrf())
                        .param("name", "").param("description", "\r\n" + paragraph))
                .andExpect(redirectedUrl(PAGE));
        expectInstanceDescriptions(excerpt + "…", "<p>" + paragraph + "</p>");

        mockMvc.perform(post(PAGE).session(admin).with(csrf())
                        .param("name", "").param("description", "x".repeat(5001)))
                .andExpect(status().isUnprocessableContent())
                .andExpect(content().string(containsString("longer than 5000 characters.")));
        mockMvc.perform(get(API)).andExpect(jsonPath("$.content").value("<p>" + paragraph + "</p>"));

        mockMvc.perform(post(PAGE).session(admin).with(csrf())
                        .param("name", "").param("description", ""))
                .andExpect(redirectedUrl(PAGE));
        mockMvc.perform(get(API))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").value(""))
                .andExpect(jsonPath("$.updated_at").value(matchesPattern(TIMESTAMP)));
        expectInstanceDescriptions("", "");
        mockMvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString(HOME_DESCRIPTION))));
    }

    @Test
    void savingRequiresAnAdminSessionAndCsrf() throws Exception {
        signUp("descriptionuser");
        var session = TestOAuth.logIn(mockMvc, "descriptionuser", PASSWORD);
        mockMvc.perform(get(PAGE).session(session)).andExpect(status().isForbidden());
        mockMvc.perform(post(PAGE).session(session).with(csrf())
                        .param("name", "").param("description", "Unauthorized"))
                .andExpect(status().isForbidden());

        TestAccounts.makeAdmin(jdbc, actors.findLocalByUsername("descriptionuser").orElseThrow().id());
        mockMvc.perform(post(PAGE).session(session).param("name", "").param("description", "Missing token"))
                .andExpect(status().isForbidden());
    }

    private void expectInstanceDescriptions(String plainText, String html) throws Exception {
        mockMvc.perform(get(INSTANCE_V1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.short_description").value(plainText))
                .andExpect(jsonPath("$.description").value(html));
        mockMvc.perform(get(INSTANCE_V2))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.description").value(plainText));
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
