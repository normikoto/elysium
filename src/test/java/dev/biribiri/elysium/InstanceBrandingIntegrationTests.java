package dev.biribiri.elysium;

import com.sksamuel.scrimage.ImmutableImage;
import com.sksamuel.scrimage.webp.WebpImageReader;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.actor.InstanceActor;
import dev.biribiri.elysium.actor.InstanceBranding;
import dev.biribiri.elysium.actor.InstanceDescription;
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
import java.util.List;
import java.util.Objects;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.not;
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
 * The server's name, description, icon, and thumbnail: the admin page that sets them, and where apps, pages, and
 * other servers read them.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = {
        "elysium.instance.base-url=https://branding.example",
        "elysium.jobs.worker-enabled=false",
        // Lower than the default, so that the tests show the setting is what's used.
        "elysium.profiles.max-image-size=200KB"
})
@AutoConfigureMockMvc
class InstanceBrandingIntegrationTests {

    private static final String PAGE = "/admin/branding";
    private static final String PASSWORD = "correct horse battery staple";
    private static final String ADMIN = "brandingadmin";
    private static final String USER = "brandinguser";
    private static final String ACTIVITY_JSON = "application/activity+json";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcClient jdbc;
    @Autowired
    private ActorService actors;
    @Autowired
    private InstanceBranding branding;
    @Autowired
    private InstanceDescription description;
    @Autowired
    private MediaProperties media;

    @BeforeEach
    void setUp() throws Exception {
        branding.saveText("", "");
        branding.removeIcon();
        branding.removeThumbnail();
        TestAccounts.makeSureAnAccountExists(actors);
        ensureAccount(ADMIN);
        ensureAccount(USER);
        TestAccounts.makeAdmin(jdbc, actors.findLocalByUsername(ADMIN).orElseThrow().id());
    }

    @Test
    void withoutANameTheDomainAndTheDescriptionsExcerptAreShown() throws Exception {
        description.save("The **long** description.");

        mockMvc.perform(get("/api/v1/instance"))
                .andExpect(jsonPath("$.title").value("branding.example"))
                .andExpect(jsonPath("$.short_description").value("The long description."))
                .andExpect(jsonPath("$.thumbnail").value(nullValue()))
                .andExpect(jsonPath("$.languages").value(contains("en")));
        mockMvc.perform(get("/api/v2/instance"))
                .andExpect(jsonPath("$.title").value("branding.example"))
                .andExpect(jsonPath("$.description").value("The long description."))
                .andExpect(jsonPath("$.thumbnail").value(nullValue()))
                .andExpect(jsonPath("$.icon").value(empty()))
                .andExpect(jsonPath("$.languages").value(contains("en")))
                .andExpect(jsonPath("$.configuration.urls.status").value(nullValue()));
        mockMvc.perform(get("/nodeinfo/2.1"))
                .andExpect(jsonPath("$.metadata.nodeName").value("branding.example"))
                .andExpect(jsonPath("$.metadata.nodeDescription").value("The long description."));
        mockMvc.perform(get(InstanceActor.PATH).accept(ACTIVITY_JSON))
                .andExpect(jsonPath("$.name").value("branding.example"))
                .andExpect(jsonPath("$.icon").doesNotExist());
        mockMvc.perform(get("/"))
                .andExpect(content().string(containsString("<title>branding.example</title>")))
                .andExpect(content().string(not(containsString("rel=\"icon\""))));
    }

    @Test
    void anAdminSetsTheNameAndDescription() throws Exception {
        var session = logIn(ADMIN);
        description.save("The long description.");

        mockMvc.perform(post(PAGE).session(session).with(csrf())
                        .param("name", "  Branding Social  ")
                        .param("description", "A place for <testing>."))
                .andExpect(redirectedUrl(PAGE));

        mockMvc.perform(get(PAGE).session(session))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("value=\"Branding Social\"")));
        mockMvc.perform(get("/api/v1/instance"))
                .andExpect(jsonPath("$.uri").value("branding.example"))
                .andExpect(jsonPath("$.title").value("Branding Social"))
                .andExpect(jsonPath("$.short_description").value("A place for <testing>."))
                .andExpect(jsonPath("$.description").value("<p>A place for &lt;testing&gt;.</p>"));
        mockMvc.perform(get("/api/v2/instance"))
                .andExpect(jsonPath("$.domain").value("branding.example"))
                .andExpect(jsonPath("$.title").value("Branding Social"))
                .andExpect(jsonPath("$.description").value("A place for <testing>."));
        mockMvc.perform(get("/nodeinfo/2.0"))
                .andExpect(jsonPath("$.metadata.nodeName").value("Branding Social"))
                .andExpect(jsonPath("$.metadata.nodeDescription").value("A place for <testing>."));
        mockMvc.perform(get(InstanceActor.PATH).accept(ACTIVITY_JSON))
                .andExpect(jsonPath("$.name").value("Branding Social"));
        mockMvc.perform(get("/"))
                .andExpect(content().string(containsString("<title>Branding Social</title>")))
                .andExpect(content().string(containsString(
                        "<meta name=\"description\" content=\"A place for &lt;testing&gt;.\">")))
                .andExpect(content().string(containsString(
                        "<meta property=\"og:site_name\" content=\"Branding Social\">")));
        mockMvc.perform(get("/search"))
                .andExpect(content().string(containsString("- Branding Social</title>")));

        // Blank text clears both, and the fallbacks are shown again.
        mockMvc.perform(post(PAGE).session(session).with(csrf()).param("name", " ").param("description", ""))
                .andExpect(redirectedUrl(PAGE));
        mockMvc.perform(get("/api/v2/instance"))
                .andExpect(jsonPath("$.title").value("branding.example"))
                .andExpect(jsonPath("$.description").value(""));
    }

    @Test
    void refusesTextThatsTooLongAndKeepsWhatWasTyped() throws Exception {
        var session = logIn(ADMIN);
        branding.saveText("Kept", "Original");
        var tooLong = "x".repeat(InstanceBranding.MAX_NAME_LENGTH + 1);

        mockMvc.perform(post(PAGE).session(session).with(csrf()).param("name", tooLong)
                        .param("description", "Draft"))
                .andExpect(content().string(containsString(">Draft</textarea>")))
                .andExpect(status().isUnprocessableContent())
                .andExpect(content().string(containsString("value=\"" + tooLong + "\"")));
        mockMvc.perform(post(PAGE).session(session).with(csrf())
                        .param("name", "Changed")
                        .param("description", "x".repeat(InstanceBranding.MAX_DESCRIPTION_LENGTH + 1)))
                .andExpect(status().isUnprocessableContent());

        assertThat(branding.current().name()).isEqualTo("Kept");
        assertThat(description.get().text()).isEqualTo("Original");
    }

    @Test
    void savingOnlyTheNameKeepsADescriptionSavedSinceThePageLoaded() throws Exception {
        var session = logIn(ADMIN);
        branding.saveText("", "Line one\nLine two");
        mockMvc.perform(get(PAGE).session(session))
                .andExpect(content().string(containsString(
                        "name=\"loadedDescription\" value=\"Line one\nLine two\"")));

        // Another admin saves a new description, after this page loaded. Browsers submit its line breaks as CRLF.
        description.save("Newer");
        mockMvc.perform(post(PAGE).session(session).with(csrf())
                        .param("name", "Renamed")
                        .param("description", "Line one\r\nLine two")
                        .param("loadedDescription", "Line one\r\nLine two"))
                .andExpect(redirectedUrl(PAGE));

        assertThat(branding.current().name()).isEqualTo("Renamed");
        assertThat(description.get().text()).isEqualTo("Newer");

        // A description that was changed is saved, even over a newer one.
        mockMvc.perform(post(PAGE).session(session).with(csrf())
                        .param("name", "Renamed")
                        .param("description", "Edited")
                        .param("loadedDescription", "Line one\r\nLine two"))
                .andExpect(redirectedUrl(PAGE));

        assertThat(description.get().text()).isEqualTo("Edited");
    }

    @Test
    void aRefusedSaveKeepsWhatThePageFirstLoaded() throws Exception {
        var session = logIn(ADMIN);
        branding.saveText("", "Loaded");
        description.save("Newer");

        mockMvc.perform(post(PAGE).session(session).with(csrf())
                        .param("name", "x".repeat(InstanceBranding.MAX_NAME_LENGTH + 1))
                        .param("description", "Draft")
                        .param("loadedDescription", "Loaded"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(content().string(containsString("name=\"loadedDescription\" value=\"Loaded\"")));
    }

    @Test
    void anAdminSetsReplacesAndRemovesTheIcon() throws Exception {
        var session = logIn(ADMIN);

        mockMvc.perform(multipart(PAGE + "/icon").file(image(800, 600)).session(session).with(csrf()))
                .andExpect(redirectedUrl(PAGE));
        var first = Objects.requireNonNull(branding.current().iconUrl());
        assertThat(first.toString()).startsWith("https://branding.example/media/");
        assertThat(size(first)).containsExactly(512, 512);
        mockMvc.perform(get("/api/v2/instance"))
                .andExpect(jsonPath("$.icon[0].src").value(first.toString()))
                .andExpect(jsonPath("$.icon[0].size").value("512x512"));
        mockMvc.perform(get(InstanceActor.PATH).accept(ACTIVITY_JSON))
                .andExpect(jsonPath("$.icon.type").value("Image"))
                .andExpect(jsonPath("$.icon.mediaType").value("image/webp"))
                .andExpect(jsonPath("$.icon.url").value(first.toString()));
        mockMvc.perform(get("/"))
                .andExpect(content().string(containsString(
                        "<link rel=\"icon\" type=\"image/webp\" href=\"" + first + "\">")));

        mockMvc.perform(multipart(PAGE + "/icon").file(image(64, 64)).session(session).with(csrf()))
                .andExpect(redirectedUrl(PAGE));
        var second = Objects.requireNonNull(branding.current().iconUrl());
        assertThat(second).isNotEqualTo(first);
        assertThat(file(second)).exists();
        assertThat(file(first)).doesNotExist();

        mockMvc.perform(post(PAGE + "/icon/delete").session(session).with(csrf()))
                .andExpect(redirectedUrl(PAGE));
        assertThat(branding.current().iconUrl()).isNull();
        assertThat(file(second)).doesNotExist();
        mockMvc.perform(get("/api/v2/instance")).andExpect(jsonPath("$.icon").value(empty()));
    }

    @Test
    void anAdminSetsAndRemovesTheThumbnail() throws Exception {
        var session = logIn(ADMIN);
        description.save("Described.");

        mockMvc.perform(multipart(PAGE + "/thumbnail").file(image(800, 600))
                        .param("description", "A snowy hill").session(session).with(csrf()))
                .andExpect(redirectedUrl(PAGE));
        var url = Objects.requireNonNull(branding.current().thumbnailUrl());
        assertThat(size(url)).containsExactly(1200, 630);
        mockMvc.perform(get("/api/v1/instance"))
                .andExpect(jsonPath("$.thumbnail").value(url.toString()));
        mockMvc.perform(get("/api/v2/instance"))
                .andExpect(jsonPath("$.thumbnail.url").value(url.toString()))
                .andExpect(jsonPath("$.thumbnail.description").value("A snowy hill"))
                .andExpect(jsonPath("$.thumbnail.blurhash").value(nullValue()))
                .andExpect(jsonPath("$.thumbnail.versions['@1x']").value(url.toString()));
        mockMvc.perform(get("/"))
                .andExpect(content().string(containsString(
                        "<meta property=\"og:image\" content=\"" + url + "\">")));

        mockMvc.perform(post(PAGE + "/thumbnail/delete").session(session).with(csrf()))
                .andExpect(redirectedUrl(PAGE));
        assertThat(file(url)).doesNotExist();
        mockMvc.perform(get("/api/v2/instance")).andExpect(jsonPath("$.thumbnail").value(nullValue()));
    }

    @Test
    void altTextCanBeEditedAndDoesNotCarryOverToANewThumbnail() throws Exception {
        var session = logIn(ADMIN);
        branding.replaceThumbnail(TestImages.png(64, 64), "");
        mockMvc.perform(post(PAGE + "/thumbnail/description").param("description", "Two trees")
                        .session(session).with(csrf()))
                .andExpect(redirectedUrl(PAGE));
        mockMvc.perform(get(PAGE).session(session))
                .andExpect(content().string(containsString("alt=\"Two trees\"")));
        mockMvc.perform(get("/api/v2/instance"))
                .andExpect(jsonPath("$.thumbnail.description").value("Two trees"));

        mockMvc.perform(multipart(PAGE + "/thumbnail").file(image(64, 64)).session(session).with(csrf()))
                .andExpect(redirectedUrl(PAGE));
        mockMvc.perform(get("/api/v2/instance"))
                .andExpect(jsonPath("$.thumbnail.description").value(""));
    }

    @Test
    void invalidAltTextLeavesTheThumbnailAndItsDescriptionIntact() throws Exception {
        var session = logIn(ADMIN);
        branding.replaceThumbnail(TestImages.png(64, 64), "Two trees");
        var original = branding.current();
        mockMvc.perform(multipart(PAGE + "/thumbnail").file(image(80, 80))
                        .param("description", "a".repeat(InstanceBranding.MAX_DESCRIPTION_LENGTH + 1))
                        .session(session).with(csrf()))
                .andExpect(status().isUnprocessableContent());
        assertThat(branding.current()).isEqualTo(original);
    }

    @Test
    void refusesUnusableImagesAndKeepsTheOldOne() throws Exception {
        var session = logIn(ADMIN);
        branding.replaceIcon(TestImages.png(64, 64));
        var kept = Objects.requireNonNull(branding.current().iconUrl());

        mockMvc.perform(multipart(PAGE + "/icon")
                        .file(new MockMultipartFile("image", "i.png", "image/png", "not an image".getBytes()))
                        .session(session).with(csrf()))
                .andExpect(status().isUnprocessableContent());
        mockMvc.perform(multipart(PAGE + "/icon")
                        .file(new MockMultipartFile("image", "i.png", "image/png", new byte[210 * 1024]))
                        .session(session).with(csrf()))
                .andExpect(status().isUnprocessableContent())
                .andExpect(content().string(containsString("larger than 200 KB")));
        mockMvc.perform(multipart(PAGE + "/thumbnail")
                        .file(new MockMultipartFile("image", "", "application/octet-stream", new byte[0]))
                        .session(session).with(csrf()))
                .andExpect(status().isUnprocessableContent())
                .andExpect(content().string(containsString("Choose an image")));

        assertThat(branding.current().iconUrl()).isEqualTo(kept);
        assertThat(file(kept)).exists();
        assertThat(branding.current().thumbnailUrl()).isNull();
    }

    @Test
    void onlyAdminsCanChangeThem() throws Exception {
        var session = logIn(USER);

        mockMvc.perform(get(PAGE).session(session)).andExpect(status().isForbidden());
        mockMvc.perform(post(PAGE).session(session).with(csrf()).param("name", "Taken over"))
                .andExpect(status().isForbidden());
        mockMvc.perform(multipart(PAGE + "/icon").file(image(64, 64)).session(session).with(csrf()))
                .andExpect(status().isForbidden());
        mockMvc.perform(multipart(PAGE + "/thumbnail").file(image(64, 64)).session(session).with(csrf()))
                .andExpect(status().isForbidden());

        var current = branding.current();
        assertThat(current.savedName()).isEmpty();
        assertThat(current.iconUrl()).isNull();
        assertThat(current.thumbnailUrl()).isNull();
    }

    private Path file(URI url) {
        return media.directory().resolve(url.getPath().substring("/media/".length()));
    }

    private List<Integer> size(URI url) throws Exception {
        var image = ImmutableImage.loader().withImageReaders(List.of(new WebpImageReader())).fromPath(file(url));
        return List.of(image.width, image.height);
    }

    private static MockMultipartFile image(int width, int height) throws Exception {
        return new MockMultipartFile("image", "branding.png", "image/png", TestImages.png(width, height));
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
