package dev.biribiri.elysium;

import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.actor.InstanceBackground;
import dev.biribiri.elysium.media.MediaProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;

import java.net.URI;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The server's background: the admin page that sets it, and where Pleroma's frontends read it.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = {
        "elysium.instance.base-url=https://background.example",
        "elysium.jobs.worker-enabled=false",
        // Lower than the default, so that the tests show the setting is what's used.
        "elysium.profiles.max-image-size=200KB"
})
@AutoConfigureMockMvc
class InstanceBackgroundIntegrationTests {

    private static final String PAGE = "/admin/background";
    private static final String CONFIGURATIONS = "/api/pleroma/frontend_configurations";
    private static final String PASSWORD = "correct horse battery staple";
    private static final String ADMIN = "backgroundadmin";
    private static final String USER = "backgrounduser";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcClient jdbc;
    @Autowired
    private ActorService actors;
    @Autowired
    private InstanceBackground background;
    @Autowired
    private MediaProperties media;

    @BeforeEach
    void setUp() throws Exception {
        background.remove();
        TestAccounts.makeSureAnAccountExists(actors);
        ensureAccount(ADMIN);
        ensureAccount(USER);
        TestAccounts.makeAdmin(jdbc, actors.findLocalByUsername(ADMIN).orElseThrow().id());
    }

    @Test
    void anAdminSetsReplacesAndRemovesTheBackground() throws Exception {
        var session = logIn(ADMIN);

        mockMvc.perform(multipart(PAGE).file(image(800, 600)).session(session).with(csrf()))
                .andExpect(redirectedUrl(PAGE));
        var first = background.url().orElseThrow();
        assertThat(first.toString()).startsWith("https://background.example/media/");
        assertThat(file(first)).exists();
        mockMvc.perform(get(PAGE).session(session))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(first.toString())));
        mockMvc.perform(get(CONFIGURATIONS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pleroma_fe.background").value(first.toString()));
        mockMvc.perform(get("/api/v1/instance"))
                .andExpect(jsonPath("$.background_image").value(first.toString()));
        mockMvc.perform(get(first.getPath())).andExpect(status().isOk());

        mockMvc.perform(multipart(PAGE).file(image(640, 480)).session(session).with(csrf()))
                .andExpect(redirectedUrl(PAGE));
        var second = background.url().orElseThrow();
        assertThat(second).isNotEqualTo(first);
        assertThat(file(second)).exists();
        assertThat(file(first)).doesNotExist();

        mockMvc.perform(post(PAGE + "/delete").session(session).with(csrf()))
                .andExpect(redirectedUrl(PAGE));
        assertThat(background.url()).isEmpty();
        assertThat(file(second)).doesNotExist();
        mockMvc.perform(get(CONFIGURATIONS))
                .andExpect(jsonPath("$.pleroma_fe.background").doesNotExist());
        mockMvc.perform(get("/api/v1/instance"))
                .andExpect(jsonPath("$.background_image").value(nullValue()));

        // Removing it again is what was asked for.
        mockMvc.perform(post(PAGE + "/delete").session(session).with(csrf()))
                .andExpect(redirectedUrl(PAGE));
    }

    @Test
    void refusesUnusableImagesAndKeepsTheOldOne() throws Exception {
        var session = logIn(ADMIN);
        background.replace(TestImages.png(64, 64));
        var kept = background.url().orElseThrow();

        mockMvc.perform(multipart(PAGE)
                        .file(new MockMultipartFile("image", "b.png", "image/png", "not an image".getBytes()))
                        .session(session).with(csrf()))
                .andExpect(status().isUnprocessableContent());
        mockMvc.perform(multipart(PAGE)
                        .file(new MockMultipartFile("image", "b.png", "image/png", new byte[210 * 1024]))
                        .session(session).with(csrf()))
                .andExpect(status().isUnprocessableContent())
                .andExpect(content().string(containsString("larger than 200 KB")));
        mockMvc.perform(multipart(PAGE)
                        .file(new MockMultipartFile("image", "", "application/octet-stream", new byte[0]))
                        .session(session).with(csrf()))
                .andExpect(status().isUnprocessableContent())
                .andExpect(content().string(containsString("Choose an image")));

        assertThat(background.url()).contains(kept);
        assertThat(file(kept)).exists();
    }

    @Test
    void onlyAdminsCanChangeIt() throws Exception {
        var session = logIn(USER);

        mockMvc.perform(get(PAGE).session(session)).andExpect(status().isForbidden());
        mockMvc.perform(multipart(PAGE).file(image(64, 64)).session(session).with(csrf()))
                .andExpect(status().isForbidden());
        mockMvc.perform(post(PAGE + "/delete").session(session).with(csrf())).andExpect(status().isForbidden());
        assertThat(background.url()).isEmpty();
    }

    @Test
    void frontendsReadItWithoutAToken() throws Exception {
        mockMvc.perform(get(CONFIGURATIONS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pleroma_fe.background").doesNotExist())
                .andExpect(jsonPath("$.pleroma_fe.loginMethod").value("token"));
    }

    private Path file(URI url) {
        return media.directory().resolve(url.getPath().substring("/media/".length()));
    }

    private static MockMultipartFile image(int width, int height) throws Exception {
        return new MockMultipartFile("image", "background.png", "image/png", TestImages.png(width, height));
    }

    private void ensureAccount(String username) throws Exception {
        if (actors.findLocalByUsername(username).isEmpty()) {
            mockMvc.perform(post("/signup").with(csrf())
                            .param("invite", TestAccounts.invite(jdbc))
                            .param("username", username)
                            .param("password", PASSWORD)
                            .param("confirmPassword", PASSWORD))
                    .andExpect(status().is3xxRedirection());
        }
    }

    private MockHttpSession logIn(String username) throws Exception {
        return TestOAuth.logIn(mockMvc, username, PASSWORD);
    }
}
