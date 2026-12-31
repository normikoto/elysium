package dev.biribiri.elysium;

import com.jayway.jsonpath.JsonPath;
import dev.biribiri.elysium.actor.Actor;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.actor.ImageDescriptions;
import dev.biribiri.elysium.actor.Profile;
import dev.biribiri.elysium.actor.ProfileChange;
import dev.biribiri.elysium.actor.ProfileImage;
import dev.biribiri.elysium.actor.ProfileService;
import dev.biribiri.elysium.actor.ProfileUpdated;
import dev.biribiri.elysium.actor.RemoteActorProfile;
import dev.biribiri.elysium.actor.RemoteProfile;
import dev.biribiri.elysium.content.CustomEmojis;
import dev.biribiri.elysium.content.NewStatus;
import dev.biribiri.elysium.content.StatusService;
import dev.biribiri.elysium.content.Visibility;
import dev.biribiri.elysium.content.RemoteEmoji;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.anEmptyMap;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Editing profiles through the client API and the settings page, and how they're shown. No job worker runs. What other
 * servers are told is tested in {@code ProfileFederationIntegrationTests}.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = {
        "elysium.instance.base-url=https://profiles.example",
        "elysium.jobs.worker-enabled=false",
        "elysium.profiles.max-fields=2",
        "elysium.profiles.max-image-size=200KB"
})
@AutoConfigureMockMvc
@RecordApplicationEvents
class ProfileIntegrationTests {

    private static final String PASSWORD = "correct horse battery staple";
    private static final String UPDATE = "/api/v1/accounts/update_credentials";
    private static final String VERIFY = "/api/v1/accounts/verify_credentials";

    /**
     * Logging in is slow because of Argon2, so each account's token is only created once.
     */
    private static final Map<String, String> TOKENS = new HashMap<>();

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcClient jdbc;
    @Autowired
    private ActorService actors;
    @Autowired
    private StatusService statuses;
    @Autowired
    private ProfileService profiles;
    @Autowired
    private CustomEmojis emojis;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private ApplicationEvents events;

    private TransactionTemplate transaction;

    @BeforeEach
    void setUp() throws Exception {
        transaction = new TransactionTemplate(transactionManager);
        TestAccounts.makeSureAnAccountExists(actors);
        token("alice");
        var alice = account("alice");
        profiles.update(alice.id(), ProfileChange.NONE
                .withDisplayName("")
                .withNote("")
                .withFields(List.of())
                .withAvatar(ProfileChange.Image.REMOVE)
                .withHeader(ProfileChange.Image.REMOVE)
                .withBackground(ProfileChange.Image.REMOVE));
    }

    // The client API

    /**
     * Its own account, since the settings it changes aren't reset between tests.
     */
    @Test
    void preferencesReportTheDefaultsAndTheSettingsThatCanChange() throws Exception {
        var bearer = "Bearer " + token("prefs");
        mockMvc.perform(get("/api/v1/preferences").header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$['posting:default:visibility']").value("public"))
                .andExpect(jsonPath("$['posting:default:sensitive']").value(false))
                .andExpect(content().string(containsString("\"posting:default:language\":null")))
                .andExpect(jsonPath("$['posting:default:quote_policy']").value("public"))
                .andExpect(jsonPath("$['posting:default:spoiler_field']").doesNotExist())
                .andExpect(jsonPath("$['reading:expand:media']").value("default"))
                .andExpect(jsonPath("$['reading:expand:spoilers']").value(false))
                .andExpect(jsonPath("$['reading:autoplay:gifs']").value(false));

        mockMvc.perform(patch(UPDATE).header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("source[quote_policy]", "followers")
                        .param("source[sensitive]", "true"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/preferences").header("Authorization", bearer))
                .andExpect(jsonPath("$['posting:default:quote_policy']").value("followers"))
                .andExpect(jsonPath("$['posting:default:sensitive']").value(true));
    }

    @Test
    void preferencesNeedReadAccounts() throws Exception {
        account("alice");
        var token = TestOAuth.userToken(mockMvc, "alice", PASSWORD, "write");
        mockMvc.perform(get("/api/v1/preferences").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/preferences")).andExpect(status().isUnauthorized());
    }

    @Test
    void changesTheProfileFromAForm() throws Exception {
        mockMvc.perform(withToken(patch(UPDATE)).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("display_name", "Alice <3")
                        .param("note", "Hello\n\nSee https://alice.example")
                        .param("fields_attributes[0][name]", "Site")
                        .param("fields_attributes[0][value]", "https://alice.example")
                        .param("fields_attributes[1][name]", "Pronouns")
                        .param("fields_attributes[1][value]", "she/her"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.display_name").value("Alice <3"))
                .andExpect(jsonPath("$.note").value(containsString("<p>Hello</p><p>See <a href=\"https://alice.example\"")))
                .andExpect(jsonPath("$.fields", hasSize(2)))
                .andExpect(jsonPath("$.fields[0].name").value("Site"))
                .andExpect(jsonPath("$.fields[0].value").value(containsString("rel=\"me nofollow noopener noreferrer\"")))
                .andExpect(jsonPath("$.fields[0].verified_at").isEmpty())
                .andExpect(jsonPath("$.fields[1].value").value("she/her"))
                .andExpect(jsonPath("$.source.note").value("Hello\n\nSee https://alice.example"))
                .andExpect(jsonPath("$.source.fields[0].value").value("https://alice.example"));

        mockMvc.perform(get("/api/v1/accounts/" + account("alice").id()))
                .andExpect(jsonPath("$.display_name").value("Alice <3"))
                .andExpect(jsonPath("$.fields", hasSize(2)));
    }

    @Test
    void readsFieldsInEachShapeClientsSend() throws Exception {
        mockMvc.perform(withToken(patch(UPDATE)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fields_attributes\":[{\"name\":\"a\",\"value\":\"1\"},{\"name\":\"b\",\"value\":\"2\"}]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fields[1].name").value("b"));

        mockMvc.perform(withToken(patch(UPDATE)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fields_attributes\":{\"1\":{\"name\":\"second\",\"value\":\"2\"},"
                                + "\"0\":{\"name\":\"first\",\"value\":\"1\"}}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fields[0].name").value("first"))
                .andExpect(jsonPath("$.fields[1].name").value("second"));

        mockMvc.perform(withToken(patch(UPDATE)).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("fields_attributes[][name]", "x", "y")
                        .param("fields_attributes[][value]", "1, 2", "3"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fields[0].value").value("1, 2"))
                .andExpect(jsonPath("$.fields[1].name").value("y"));

        // Blank rows are how fields are removed.
        mockMvc.perform(withToken(patch(UPDATE)).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("fields_attributes[0][name]", "")
                        .param("fields_attributes[0][value]", "")
                        .param("fields_attributes[1][name]", "kept")
                        .param("fields_attributes[1][value]", "yes"))
                .andExpect(jsonPath("$.fields", hasSize(1)))
                .andExpect(jsonPath("$.fields[0].name").value("kept"));
    }

    @Test
    void leavesOutWhatIsntSentAndClearsWhatsEmpty() throws Exception {
        mockMvc.perform(withToken(patch(UPDATE)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"display_name\":\"Alice\",\"note\":\"Bio\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(withToken(patch(UPDATE)).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("hide_collections", "false"))
                .andExpect(jsonPath("$.display_name").value("Alice"))
                .andExpect(jsonPath("$.note").value("<p>Bio</p>"));

        mockMvc.perform(withToken(patch(UPDATE)).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("note", ""))
                .andExpect(jsonPath("$.display_name").value("Alice"))
                .andExpect(jsonPath("$.note").value(""));
    }

    /**
     * What pleroma-fe's profile editor sends at {@code 1b1a2219d8}, with the values it reads back from the account.
     */
    @Test
    void savesPleromaFesProfileEditor() throws Exception {
        var bearer = "Bearer " + token("pleromafe");
        mockMvc.perform(get(VERIFY).header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source.pleroma.show_role").value(false))
                .andExpect(jsonPath("$.source.pleroma.no_rich_text").value(false))
                .andExpect(jsonPath("$.source.pleroma.discoverable").value(false))
                .andExpect(jsonPath("$.source.pleroma.actor_type").value("Person"))
                .andExpect(jsonPath("$.source.pleroma.language").value("en"))
                .andExpect(jsonPath("$.pleroma.show_birthday").value(false))
                .andExpect(jsonPath("$.pleroma.hide_follows").value(false))
                .andExpect(jsonPath("$.pleroma.hide_followers").value(false))
                .andExpect(jsonPath("$.pleroma.hide_follows_count").value(false))
                .andExpect(jsonPath("$.pleroma.hide_followers_count").value(false))
                .andExpect(jsonPath("$.pleroma.hide_favorites").value(true))
                .andExpect(jsonPath("$.pleroma.allow_following_move").value(true))
                .andExpect(jsonPath("$.pleroma.accepts_chat_messages").value(false));

        mockMvc.perform(multipart(HttpMethod.PATCH, UPDATE).header("Authorization", bearer)
                        .param("note", "Hello")
                        .param("display_name", "Pleroma FE")
                        .param("fields_attributes[0][name]", "Site")
                        .param("fields_attributes[0][value]", "example")
                        .param("show_role", "false")
                        .param("birthday", "")
                        .param("show_birthday", "false")
                        .param("actor_type", "Service"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.display_name").value("Pleroma FE"))
                .andExpect(jsonPath("$.fields[0].name").value("Site"))
                .andExpect(jsonPath("$.bot").value(true))
                .andExpect(jsonPath("$.source.pleroma.actor_type").value("Service"));

        mockMvc.perform(patch(UPDATE).header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"actor_type\":\"Person\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.bot").value(false));
    }

    @Test
    void anAdminCanShowTheirRole() throws Exception {
        var bearer = "Bearer " + token("roleadmin");
        var id = account("roleadmin").id();
        TestAccounts.makeAdmin(jdbc, id);
        mockMvc.perform(get(VERIFY).header("Authorization", bearer))
                .andExpect(jsonPath("$.source.pleroma.show_role").value(false))
                .andExpect(jsonPath("$.roles", hasSize(0)))
                .andExpect(jsonPath("$.pleroma.is_admin").value(true))
                .andExpect(jsonPath("$.pleroma.is_moderator").value(false));
        mockMvc.perform(get("/api/v1/accounts/" + id))
                .andExpect(jsonPath("$.roles", hasSize(0)))
                .andExpect(jsonPath("$.pleroma.is_admin").doesNotExist());
        mockMvc.perform(get("/users/roleadmin").accept(MediaType.TEXT_HTML))
                .andExpect(content().string(not(containsString("profile-label\">Admin"))));

        mockMvc.perform(patch(UPDATE).header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"show_role\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source.pleroma.show_role").value(true))
                .andExpect(jsonPath("$.roles[0].id").value("admin"))
                .andExpect(jsonPath("$.roles[0].name").value("Admin"))
                .andExpect(jsonPath("$.roles[0].color").value(""));
        mockMvc.perform(get("/api/v1/accounts/" + id))
                .andExpect(jsonPath("$.roles[0].name").value("Admin"))
                .andExpect(jsonPath("$.pleroma.is_admin").value(true))
                .andExpect(jsonPath("$.pleroma.is_moderator").value(false));
        mockMvc.perform(get("/users/roleadmin").accept(MediaType.TEXT_HTML))
                .andExpect(content().string(containsString("profile-label\">Admin")));

        mockMvc.perform(multipart(HttpMethod.PATCH, UPDATE).header("Authorization", bearer).param("show_role", "false"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.roles", hasSize(0)));
        mockMvc.perform(get("/api/v1/accounts/" + id))
                .andExpect(jsonPath("$.roles", hasSize(0)));
    }

    @Test
    void aRegularUsersRoleIsNeverShown() throws Exception {
        var bearer = "Bearer " + token("roleuser");
        mockMvc.perform(patch(UPDATE).header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"show_role\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source.pleroma.show_role").value(true))
                .andExpect(jsonPath("$.roles", hasSize(0)))
                .andExpect(jsonPath("$.pleroma.is_admin").value(false));
        mockMvc.perform(get("/api/v1/accounts/" + account("roleuser").id()))
                .andExpect(jsonPath("$.roles", hasSize(0)))
                .andExpect(jsonPath("$.pleroma.is_admin").doesNotExist());

        // The page has no checkbox for a regular user, so saving it keeps what they chose.
        var session = TestOAuth.logIn(mockMvc, "roleuser", PASSWORD);
        mockMvc.perform(get("/settings").session(session))
                .andExpect(content().string(not(containsString("name=\"showRole\""))));
        mockMvc.perform(post("/settings").session(session).with(csrf()))
                .andExpect(redirectedUrl("/settings?saved"));
        mockMvc.perform(get(VERIFY).header("Authorization", bearer))
                .andExpect(jsonPath("$.source.pleroma.show_role").value(true));
    }

    @Test
    void theSettingsPageShowsAnAdminsRole() throws Exception {
        var id = account("rolesettings").id();
        TestAccounts.makeAdmin(jdbc, id);
        var session = TestOAuth.logIn(mockMvc, "rolesettings", PASSWORD);
        mockMvc.perform(get("/settings").session(session))
                .andExpect(content().string(containsString("name=\"showRole\"")));

        mockMvc.perform(post("/settings").session(session).with(csrf()).param("showRole", "true"))
                .andExpect(redirectedUrl("/settings?saved"));
        mockMvc.perform(get("/api/v1/accounts/" + id))
                .andExpect(jsonPath("$.roles[0].name").value("Admin"));

        mockMvc.perform(post("/settings").session(session).with(csrf()))
                .andExpect(redirectedUrl("/settings?saved"));
        mockMvc.perform(get("/api/v1/accounts/" + id))
                .andExpect(jsonPath("$.roles", hasSize(0)));
    }

    @Test
    void hidingFollowersOrFollowsHidesBoth() throws Exception {
        var bearer = "Bearer " + token("pleromahide");
        mockMvc.perform(patch(UPDATE).header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"hide_followers\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hide_collections").value(true))
                .andExpect(jsonPath("$.pleroma.hide_follows").value(true))
                .andExpect(jsonPath("$.pleroma.hide_followers").value(true));
        mockMvc.perform(get("/api/v1/accounts/" + account("pleromahide").id()))
                .andExpect(jsonPath("$.pleroma.hide_follows").value(true))
                .andExpect(jsonPath("$.pleroma.hide_followers").value(true))
                .andExpect(jsonPath("$.fqn").value("pleromahide@profiles.example"))
                .andExpect(jsonPath("$.pleroma.hide_follows_count").value(false))
                .andExpect(jsonPath("$.pleroma.hide_followers_count").value(false))
                .andExpect(jsonPath("$.pleroma.hide_favorites").value(true))
                .andExpect(jsonPath("$.pleroma.show_birthday").doesNotExist());

        mockMvc.perform(patch(UPDATE).header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"hide_follows\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hide_collections").value(false));

        mockMvc.perform(patch(UPDATE).header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"hide_follows\":true,\"hide_followers\":false}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error").value(containsString("hide_followers")));
        assertThat(actors.hidesCollections(account("pleromahide").id())).isFalse();
    }

    @Test
    void hidesFollowersAndFollowsFromSource() throws Exception {
        var bearer = "Bearer " + token("sourcehide");
        mockMvc.perform(get("/api/v1/accounts/verify_credentials").header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source.hide_collections").value(false));

        mockMvc.perform(patch(UPDATE).header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"source\":{\"hide_collections\":true}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hide_collections").value(true))
                .andExpect(jsonPath("$.source.hide_collections").value(true));

        mockMvc.perform(patch(UPDATE).header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("source[hide_collections]", "false"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hide_collections").value(false))
                .andExpect(jsonPath("$.source.hide_collections").value(false));

        for (var key : List.of("hide_collections", "hide_follows")) {
            mockMvc.perform(patch(UPDATE).header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"" + key + "\":false,\"source\":{\"hide_collections\":true}}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.source.hide_collections").value(false));
        }
    }

    @Test
    void acceptsPleromasSettingsOnlyWithWhatElysiumDoes() throws Exception {
        var bearer = "Bearer " + token("pleromafixed");
        var fixed = Map.of(
                "hide_follows_count", false,
                "hide_followers_count", false,
                "hide_favorites", true,
                "allow_following_move", true,
                "accepts_chat_messages", false,
                "no_rich_text", false,
                "show_birthday", false);
        for (var setting : fixed.entrySet()) {
            mockMvc.perform(patch(UPDATE).header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"" + setting.getKey() + "\":" + setting.getValue() + "}"))
                    .andExpect(status().isOk());
            mockMvc.perform(patch(UPDATE).header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"display_name\":\"Changed\",\"" + setting.getKey() + "\":"
                                    + !setting.getValue() + "}"))
                    .andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.error").value(containsString(setting.getKey())));
        }

        for (var language : List.of("en", "en,ja", "en_US", "")) {
            mockMvc.perform(patch(UPDATE).header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"language\":\"" + language + "\"}"))
                    .andExpect(status().isOk());
        }
        mockMvc.perform(patch(UPDATE).header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"display_name\":\"Changed\",\"language\":\"ja,en\"}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error").value(containsString("language")));

        mockMvc.perform(patch(UPDATE).header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"display_name\":\"Changed\",\"birthday\":\"2000-01-01\"}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error").value(containsString("birthday")));
        mockMvc.perform(patch(UPDATE).header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"display_name\":\"Changed\",\"actor_type\":\"Group\"}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error").value(containsString("actor_type")));
        mockMvc.perform(patch(UPDATE).header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"actor_type\":\"Service\",\"bot\":false}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error").value(containsString("actor_type")));

        var profile = profiles.find(account("pleromafixed").id());
        assertThat(profile.displayName()).isNotEqualTo("Changed");
        assertThat(profile.bot()).isFalse();
    }

    @Test
    void refusesWhatBreaksALimitAndChangesNothing() throws Exception {
        mockMvc.perform(withToken(patch(UPDATE)).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("display_name", "x".repeat(ProfileService.MAX_DISPLAY_NAME + 1))
                        .param("note", "changed"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error").value(containsString("Display name")));
        mockMvc.perform(withToken(patch(UPDATE)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fields_attributes\":[{\"name\":\"a\",\"value\":\"1\"},{\"name\":\"b\",\"value\":\"2\"},"
                                + "{\"name\":\"c\",\"value\":\"3\"}]}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error").value(containsString("2")));
        mockMvc.perform(withToken(patch(UPDATE)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fields_attributes\":\"nope\"}"))
                .andExpect(status().isUnprocessableContent());
        mockMvc.perform(withToken(patch(UPDATE)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"display_name\":42}"))
                .andExpect(status().isUnprocessableContent());

        assertThat(profiles.find(account("alice").id()).note()).isEmpty();
    }

    @Test
    void acceptsSettingsItDoesntHaveOnlyWithTheValuesItReports() throws Exception {
        mockMvc.perform(withToken(patch(UPDATE)).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("display_name", "Alice")
                        .param("locked", "false")
                        .param("source[privacy]", "public")
                        .param("source[language]", ""))
                .andExpect(status().isOk());
        mockMvc.perform(withToken(patch(UPDATE)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"locked\":false,\"source\":{\"privacy\":\"public\"}}"))
                .andExpect(status().isOk());

        mockMvc.perform(withToken(patch(UPDATE)).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("display_name", "Changed")
                        .param("source[attribution_domains]", "example.com"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error").value(containsString("source[attribution_domains]")));
        mockMvc.perform(withToken(patch(UPDATE)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"source\":{\"attribution_domains\":[\"example.com\"]}}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error").value(containsString("source[attribution_domains]")));
        assertThat(profiles.find(account("alice").id()).displayName()).isEqualTo("Alice");
    }

    /**
     * Its own account, since the settings it changes aren't reset between tests.
     */
    @Test
    void savesTheDefaultVisibility() throws Exception {
        var bearer = "Bearer " + token("privacy");
        mockMvc.perform(patch(UPDATE).header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("source[privacy]", "unlisted"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source.privacy").value("unlisted"));
        mockMvc.perform(patch(UPDATE).header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"source\":{\"privacy\":\"private\"}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source.privacy").value("private"));
        mockMvc.perform(get("/api/v1/preferences").header("Authorization", bearer))
                .andExpect(jsonPath("$['posting:default:visibility']").value("private"));
        mockMvc.perform(get("/api/v1/accounts/verify_credentials").header("Authorization", bearer))
                .andExpect(jsonPath("$.source.privacy").value("private"));

        for (var refused : List.of("direct", "everyone")) {
            mockMvc.perform(patch(UPDATE).header("Authorization", bearer)
                            .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                            .param("display_name", "Changed")
                            .param("source[privacy]", refused))
                    .andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.error").value(containsString("source[privacy]")));
        }
        mockMvc.perform(patch(UPDATE).header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"source\":{\"privacy\":true}}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error").value(containsString("source[privacy]")));
        mockMvc.perform(get("/api/v1/accounts/verify_credentials").header("Authorization", bearer))
                .andExpect(jsonPath("$.display_name").value(not("Changed")))
                .andExpect(jsonPath("$.source.privacy").value("private"));
    }

    /**
     * Its own account, since the settings it changes aren't reset between tests.
     */
    @Test
    void savesTheDefaultLanguage() throws Exception {
        var bearer = "Bearer " + token("speaker");
        mockMvc.perform(get("/api/v1/accounts/verify_credentials").header("Authorization", bearer))
                .andExpect(jsonPath("$.source.language").value(""));
        mockMvc.perform(patch(UPDATE).header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("source[language]", " fr "))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source.language").value("fr"));
        mockMvc.perform(patch(UPDATE).header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"source\":{\"language\":\"pt-BR\"}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source.language").value("pt-BR"));
        mockMvc.perform(get("/api/v1/preferences").header("Authorization", bearer))
                .andExpect(jsonPath("$['posting:default:language']").value("pt-BR"));

        // A form that doesn't send it leaves it, as does one that's refused for something else.
        mockMvc.perform(patch(UPDATE).header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("source[privacy]", "public"))
                .andExpect(jsonPath("$.source.language").value("pt-BR"));
        for (var refused : List.of("not a language", "e")) {
            mockMvc.perform(patch(UPDATE).header("Authorization", bearer)
                            .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                            .param("display_name", "Changed")
                            .param("source[language]", refused))
                    .andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.error").value(containsString("source[language]")));
        }
        mockMvc.perform(patch(UPDATE).header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"source\":{\"language\":42}}"))
                .andExpect(status().isUnprocessableContent());
        mockMvc.perform(get("/api/v1/accounts/verify_credentials").header("Authorization", bearer))
                .andExpect(jsonPath("$.display_name").value(not("Changed")))
                .andExpect(jsonPath("$.source.language").value("pt-BR"));

        // Empty removes it, as on Mastodon, and a JSON null does too.
        mockMvc.perform(patch(UPDATE).header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("source[language]", ""))
                .andExpect(jsonPath("$.source.language").value(""));
        mockMvc.perform(get("/api/v1/preferences").header("Authorization", bearer))
                .andExpect(content().string(containsString("\"posting:default:language\":null")));
        mockMvc.perform(patch(UPDATE).header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"source\":{\"language\":\"de\"}}"))
                .andExpect(jsonPath("$.source.language").value("de"));
        mockMvc.perform(patch(UPDATE).header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"source\":{\"language\":null}}"))
                .andExpect(jsonPath("$.source.language").value(""));
    }

    @Test
    void changesWhetherAnyonesSearchCanFindTheAccountsStatuses() throws Exception {
        var alice = account("alice");
        mockMvc.perform(get("/api/v1/accounts/" + alice.id())).andExpect(jsonPath("$.indexable").value(false));

        mockMvc.perform(withToken(patch(UPDATE)).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("indexable", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.indexable").value(true))
                .andExpect(jsonPath("$.source.indexable").value(true));
        mockMvc.perform(get("/users/alice").accept("application/activity+json"))
                .andExpect(jsonPath("$.indexable").value(true))
                .andExpect(jsonPath("$['@context'][2].indexable").value("toot:indexable"));

        mockMvc.perform(withToken(patch(UPDATE)).contentType(MediaType.APPLICATION_JSON).content("{\"indexable\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.indexable").value(false));
        assertThat(profiles.find(alice.id()).indexable()).isFalse();
    }

    @Test
    void acceptsIndexableInSourceUnlessTheTopLevelValueIsGiven() throws Exception {
        mockMvc.perform(withToken(get(VERIFY)))
                .andExpect(jsonPath("$.source.indexable").value(false));
        mockMvc.perform(withToken(patch(UPDATE)).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"source":{"indexable":true}}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.indexable").value(true));
        mockMvc.perform(withToken(get(VERIFY)))
                .andExpect(jsonPath("$.source.indexable").value(true));
        mockMvc.perform(withToken(patch(UPDATE)).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("source[indexable]", "false"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source.indexable").value(false));
        mockMvc.perform(withToken(patch(UPDATE)).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"indexable":false,"source":{"indexable":true}}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source.indexable").value(false));
    }

    @Test
    void changesWhetherTheAccountIsInTheDirectory() throws Exception {
        var alice = account("alice");
        mockMvc.perform(get("/api/v1/accounts/" + alice.id())).andExpect(jsonPath("$.discoverable").value(false));

        mockMvc.perform(withToken(patch(UPDATE)).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("discoverable", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.discoverable").value(true))
                .andExpect(jsonPath("$.source.discoverable").value(true));
        mockMvc.perform(get("/users/alice").accept("application/activity+json"))
                .andExpect(jsonPath("$.discoverable").value(true))
                .andExpect(jsonPath("$['@context'][2].discoverable").value("toot:discoverable"));

        mockMvc.perform(withToken(patch(UPDATE)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"discoverable\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.discoverable").value(false));
        assertThat(profiles.find(alice.id()).discoverable()).isFalse();

        mockMvc.perform(withToken(patch(UPDATE)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"source\":{\"privacy\":\"public\",\"discoverable\":true}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source.discoverable").value(true));
        mockMvc.perform(withToken(patch(UPDATE)).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("source[discoverable]", "false"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.discoverable").value(false));
    }

    @Test
    void marksTheAccountAsABotOrACat() throws Exception {
        var alice = account("alice");
        mockMvc.perform(get("/api/v1/accounts/" + alice.id()))
                .andExpect(jsonPath("$.bot").value(false))
                .andExpect(jsonPath("$.is_cat").value(false));
        mockMvc.perform(get("/users/alice").accept("application/activity+json"))
                .andExpect(jsonPath("$.type").value("Person"))
                .andExpect(jsonPath("$.isCat").value(false));
        events.clear();

        mockMvc.perform(withToken(patch(UPDATE)).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("bot", "true")
                        .param("is_cat", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.bot").value(true))
                .andExpect(jsonPath("$.is_cat").value(true));
        assertThat(events.stream(ProfileUpdated.class)).hasSize(1);
        mockMvc.perform(get("/users/alice").accept("application/activity+json"))
                .andExpect(jsonPath("$.type").value("Service"))
                .andExpect(jsonPath("$.isCat").value(true))
                .andExpect(jsonPath("$['@context'][2].isCat").value("misskey:isCat"))
                .andExpect(jsonPath("$['@context'][2].misskey").value("https://misskey-hub.net/ns#"));
        mockMvc.perform(get("/users/alice").accept(MediaType.TEXT_HTML))
                .andExpect(content().string(containsString("<span class=\"profile-label\">Bot</span>")))
                .andExpect(content().string(containsString("<span class=\"profile-label\">Cat</span>")));

        mockMvc.perform(withToken(patch(UPDATE)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"bot\":false,\"is_cat\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.bot").value(false))
                .andExpect(jsonPath("$.is_cat").value(false));
        assertThat(profiles.find(alice.id()).bot()).isFalse();
        assertThat(profiles.find(alice.id()).cat()).isFalse();
        mockMvc.perform(get("/users/alice").accept(MediaType.TEXT_HTML))
                .andExpect(content().string(not(containsString("profile-label"))));
    }

    @Test
    void theSettingsPageTurnsEachSwitchOnAndOff() throws Exception {
        var session = TestOAuth.logIn(mockMvc, "alice", PASSWORD);
        Map<String, Function<Profile, Boolean>> switches = Map.of(
                "bot", Profile::bot,
                "cat", Profile::cat,
                "indexable", Profile::indexable,
                "discoverable", Profile::discoverable);

        for (var entry : switches.entrySet()) {
            mockMvc.perform(get("/settings").session(session))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("name=\"" + entry.getKey() + "\"")));

            mockMvc.perform(post("/settings").session(session).with(csrf()).param(entry.getKey(), "true"))
                    .andExpect(redirectedUrl("/settings?saved"));
            assertThat(entry.getValue().apply(profiles.find(account("alice").id()))).as(entry.getKey()).isTrue();

            mockMvc.perform(post("/settings").session(session).with(csrf()))
                    .andExpect(redirectedUrl("/settings?saved"));
            assertThat(entry.getValue().apply(profiles.find(account("alice").id()))).as(entry.getKey()).isFalse();
        }
    }

    /**
     * Its own account, since the settings it changes aren't reset between tests.
     */
    @Test
    void theSettingsPageChangesThePostingDefaults() throws Exception {
        var bearer = "Bearer " + token("poster");
        var session = TestOAuth.logIn(mockMvc, "poster", PASSWORD);
        mockMvc.perform(get("/settings").session(session))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("name=\"visibility\"")))
                .andExpect(content().string(not(containsString("value=\"direct\""))));

        mockMvc.perform(post("/settings").session(session).with(csrf())
                        .param("visibility", "private")
                        .param("sensitive", "true")
                        .param("quotePolicy", "followers")
                        .param("quoteOthers", "review"))
                .andExpect(redirectedUrl("/settings?saved"));
        mockMvc.perform(get("/api/v1/accounts/verify_credentials").header("Authorization", bearer))
                .andExpect(jsonPath("$.source.privacy").value("private"))
                .andExpect(jsonPath("$.source.sensitive").value(true))
                .andExpect(jsonPath("$.source.quote_policy").value("followers"))
                .andExpect(jsonPath("$.source.quote_others").value("review"));
        mockMvc.perform(get("/settings").session(session))
                .andExpect(content().string(containsString("<option value=\"private\" selected=\"selected\">")));

        // A form without the menus leaves them as they are, and the unticked box turns sensitive media off.
        mockMvc.perform(post("/settings").session(session).with(csrf()))
                .andExpect(redirectedUrl("/settings?saved"));
        mockMvc.perform(get("/api/v1/accounts/verify_credentials").header("Authorization", bearer))
                .andExpect(jsonPath("$.source.privacy").value("private"))
                .andExpect(jsonPath("$.source.sensitive").value(false))
                .andExpect(jsonPath("$.source.quote_policy").value("followers"));

        for (var refused : Map.of("visibility", "direct", "quotePolicy", "everyone", "quoteOthers", "")
                .entrySet()) {
            mockMvc.perform(post("/settings").session(session).with(csrf())
                            .param(refused.getKey(), refused.getValue()))
                    .andExpect(status().isBadRequest());
        }
        mockMvc.perform(get("/api/v1/accounts/verify_credentials").header("Authorization", bearer))
                .andExpect(jsonPath("$.source.privacy").value("private"));
    }

    /**
     * Its own account, since the settings it changes aren't reset between tests.
     */
    @Test
    void theSettingsPageChangesTheDefaultLanguage() throws Exception {
        var bearer = "Bearer " + token("linguist");
        var session = TestOAuth.logIn(mockMvc, "linguist", PASSWORD);
        mockMvc.perform(get("/settings").session(session))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("<option value=\"\" selected=\"selected\">None</option>")))
                .andExpect(content().string(containsString("<option value=\"fr\">French</option>")));

        mockMvc.perform(post("/settings").session(session).with(csrf()).param("language", "fr"))
                .andExpect(redirectedUrl("/settings?saved"));
        mockMvc.perform(get("/api/v1/accounts/verify_credentials").header("Authorization", bearer))
                .andExpect(jsonPath("$.source.language").value("fr"));
        mockMvc.perform(get("/settings").session(session))
                .andExpect(content().string(containsString("<option value=\"fr\" selected=\"selected\">French</option>")));

        // One an app chose that isn't on the menu is offered too, so that saving the page keeps it.
        mockMvc.perform(patch(UPDATE).header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("source[language]", "pt-BR"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/settings").session(session))
                .andExpect(content().string(containsString(
                        "<option value=\"pt-BR\" selected=\"selected\">Portuguese (Brazil)</option>")));
        mockMvc.perform(post("/settings").session(session).with(csrf()))
                .andExpect(redirectedUrl("/settings?saved"));
        mockMvc.perform(get("/api/v1/accounts/verify_credentials").header("Authorization", bearer))
                .andExpect(jsonPath("$.source.language").value("pt-BR"));

        mockMvc.perform(post("/settings").session(session).with(csrf()).param("language", "not a language"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/settings").session(session).with(csrf()).param("language", ""))
                .andExpect(redirectedUrl("/settings?saved"));
        mockMvc.perform(get("/api/v1/accounts/verify_credentials").header("Authorization", bearer))
                .andExpect(jsonPath("$.source.language").value(""));
    }

    /**
     * Its own account, since the settings it changes aren't reset between tests.
     */
    @Test
    void theSettingsPageChangesTheReadingPreferences() throws Exception {
        var bearer = "Bearer " + token("reader");
        var session = TestOAuth.logIn(mockMvc, "reader", PASSWORD);
        mockMvc.perform(get("/settings").session(session))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("name=\"expandMedia\"")))
                .andExpect(content().string(containsString("name=\"expandSpoilers\"")));

        mockMvc.perform(post("/settings").session(session).with(csrf())
                        .param("expandMedia", "hide_all")
                        .param("expandSpoilers", "true"))
                .andExpect(redirectedUrl("/settings?saved"));
        mockMvc.perform(get("/api/v1/preferences").header("Authorization", bearer))
                .andExpect(jsonPath("$['reading:expand:media']").value("hide_all"))
                .andExpect(jsonPath("$['reading:expand:spoilers']").value(true));
        mockMvc.perform(get("/settings").session(session))
                .andExpect(content().string(containsString("<option value=\"hide_all\" selected=\"selected\">")));

        // A form without the menu leaves it as it is, and the unticked box collapses content warnings again.
        mockMvc.perform(post("/settings").session(session).with(csrf()))
                .andExpect(redirectedUrl("/settings?saved"));
        mockMvc.perform(get("/api/v1/preferences").header("Authorization", bearer))
                .andExpect(jsonPath("$['reading:expand:media']").value("hide_all"))
                .andExpect(jsonPath("$['reading:expand:spoilers']").value(false));

        mockMvc.perform(post("/settings").session(session).with(csrf()).param("expandMedia", "everything"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/preferences").header("Authorization", bearer))
                .andExpect(jsonPath("$['reading:expand:media']").value("hide_all"));
    }

    @Test
    void uploadsReplacesAndRemovesImages() throws Exception {
        var first = uploadAvatar(TestImages.png(64, 64));
        assertThat(first).startsWith("https://profiles.example/media/").endsWith(".webp");
        mockMvc.perform(get(URI.create(first).getPath()))
                .andExpect(status().isOk())
                .andExpect(content().contentType("image/webp"))
                .andExpect(header().string("Cache-Control", containsString("immutable")));

        var second = uploadAvatar(TestImages.png(32, 32));
        assertThat(second).isNotEqualTo(first);
        mockMvc.perform(get(URI.create(first).getPath())).andExpect(status().isNotFound());

        mockMvc.perform(withToken(delete("/api/v1/profile/avatar")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.avatar").value(endsWith("/images/missing.png")));
        mockMvc.perform(get(URI.create(second).getPath())).andExpect(status().isNotFound());
        mockMvc.perform(withToken(delete("/api/v1/profile/header"))).andExpect(status().isOk());
    }

    @Test
    void setsAndRemovesABackgroundThroughPleromasApi() throws Exception {
        mockMvc.perform(withToken(get("/api/v1/accounts/verify_credentials")))
                .andExpect(jsonPath("$.pleroma.background_image").isEmpty());

        var first = uploadBackground(TestImages.png(300, 40));
        assertThat(first).startsWith("https://profiles.example/media/").endsWith(".webp");
        mockMvc.perform(withToken(get("/api/v1/accounts/verify_credentials")))
                .andExpect(jsonPath("$.pleroma.background_image").value(first));
        mockMvc.perform(get("/api/v1/accounts/" + account("alice").id()))
                .andExpect(jsonPath("$.pleroma.background_image").value(first));

        // An empty file input keeps it, and an empty value instead of a file removes it, as on Pleroma.
        mockMvc.perform(withToken(multipart(HttpMethod.PATCH, UPDATE)
                        .file(new MockMultipartFile("pleroma_background_image", "", "application/octet-stream", new byte[0]))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pleroma.background_image").value(first));
        mockMvc.perform(withToken(patch(UPDATE)).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("pleroma_background_image", ""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pleroma.background_image").isEmpty());
        mockMvc.perform(get(URI.create(first).getPath())).andExpect(status().isNotFound());

        var second = uploadBackground(TestImages.png(40, 300));
        mockMvc.perform(withToken(patch(UPDATE)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"pleroma_background_image\":null}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pleroma.background_image").value(second));
        mockMvc.perform(withToken(patch(UPDATE)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"pleroma_background_image\":\"\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pleroma.background_image").isEmpty());
        mockMvc.perform(get(URI.create(second).getPath())).andExpect(status().isNotFound());

        mockMvc.perform(withToken(patch(UPDATE)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"pleroma_background_image\":\"https://example.com/b.png\"}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error").value(containsString("multipart")));
    }

    @Test
    void describesEachImageAndSendsItsDescriptionToOtherServers() throws Exception {
        mockMvc.perform(withToken(get("/api/v1/accounts/verify_credentials")))
                .andExpect(jsonPath("$.avatar_description").value(""))
                .andExpect(jsonPath("$.header_description").value(""))
                .andExpect(jsonPath("$.pleroma.background_image_description").isEmpty());

        // There's nothing to describe yet.
        mockMvc.perform(withToken(patch(UPDATE)).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("avatar_description", "Nothing"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.avatar_description").value(""));

        var body = mockMvc.perform(withToken(multipart(HttpMethod.PATCH, UPDATE)
                        .file(new MockMultipartFile("avatar", "a.png", "image/png", TestImages.png(20, 20)))
                        .file(new MockMultipartFile("header", "h.png", "image/png", TestImages.png(60, 20)))
                        .file(new MockMultipartFile("pleroma_background_image", "b.png", "image/png", TestImages.png(20, 20)))
                        .param("avatar_description", " A cat ")
                        .param("header_description", "Hills")
                        .param("pleroma_background_image_description", "Stars")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.avatar_description").value("A cat"))
                .andExpect(jsonPath("$.header_description").value("Hills"))
                .andExpect(jsonPath("$.pleroma.background_image_description").value("Stars"))
                .andReturn().getResponse().getContentAsString();
        String avatar = JsonPath.read(body, "$.avatar");

        // Only the text changes, and a JSON null leaves a description as it is.
        events.clear();
        mockMvc.perform(withToken(patch(UPDATE)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"avatar_description\":\"A black cat\",\"header_description\":null}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.avatar").value(avatar))
                .andExpect(jsonPath("$.avatar_description").value("A black cat"))
                .andExpect(jsonPath("$.header_description").value("Hills"));
        assertThat(events.stream(ProfileUpdated.class)).hasSize(1);

        mockMvc.perform(get("/users/alice").accept("application/activity+json"))
                .andExpect(jsonPath("$.icon.name").value("A black cat"))
                .andExpect(jsonPath("$.image.name").value("Hills"))
                .andExpect(jsonPath("$.backgroundUrl.name").value("Stars"));
        mockMvc.perform(get("/users/alice").accept(MediaType.TEXT_HTML))
                .andExpect(content().string(containsString("alt=\"A black cat\"")))
                .andExpect(content().string(containsString("alt=\"Hills\"")));

        // A new image keeps the description, an empty one removes it, and so does removing the image.
        uploadAvatar(TestImages.png(30, 30));
        mockMvc.perform(withToken(get("/api/v1/accounts/verify_credentials")))
                .andExpect(jsonPath("$.avatar_description").value("A black cat"));
        mockMvc.perform(withToken(patch(UPDATE)).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("avatar_description", ""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.avatar_description").value(""));
        mockMvc.perform(get("/users/alice").accept("application/activity+json"))
                .andExpect(jsonPath("$.icon.url").exists())
                .andExpect(jsonPath("$.icon.name").doesNotExist());
        mockMvc.perform(withToken(delete("/api/v1/profile/header")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.header_description").value(""));
        uploadAvatar(TestImages.png(30, 30));
        mockMvc.perform(withToken(multipart(HttpMethod.PATCH, UPDATE)
                        .file(new MockMultipartFile("header", "h.png", "image/png", TestImages.png(60, 20)))))
                .andExpect(jsonPath("$.header_description").value(""));
    }

    @Test
    void refusesADescriptionThatsTooLongOrHasNulAndChangesNothing() throws Exception {
        uploadAvatar(TestImages.png(20, 20));
        mockMvc.perform(withToken(patch(UPDATE)).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("avatar_description", "x".repeat(ImageDescriptions.MAX_LENGTH)))
                .andExpect(status().isOk());

        mockMvc.perform(withToken(patch(UPDATE)).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("display_name", "Changed")
                        .param("avatar_description", "x".repeat(ImageDescriptions.MAX_LENGTH + 1)))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error").value(containsString("Avatar description is too long")));
        mockMvc.perform(withToken(patch(UPDATE)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"pleroma_background_image_description\":\"a\\u0000b\"}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error").value(containsString("NUL")));
        mockMvc.perform(withToken(patch(UPDATE)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"avatar_description\":1}"))
                .andExpect(status().isUnprocessableContent());

        var profile = profiles.find(account("alice").id());
        assertThat(profile.displayName()).isEmpty();
        assertThat(requireNonNull(profile.avatar()).description()).isEqualTo("x".repeat(ImageDescriptions.MAX_LENGTH));
    }

    @Test
    void showsTheDescriptionsOfAnAccountOnAnotherServersImages() throws Exception {
        var host = "r" + UUID.randomUUID() + ".test";
        var uri = URI.create("https://" + host + "/users/heidi");
        var avatar = URI.create("https://media." + host + "/avatar.png");
        // The header's description has no header to go with.
        var profile = new RemoteProfile("", "", "", avatar, null, null, List.of(), false, false, false, false, false,
                false, null, null, List.of(), null, new ImageDescriptions("A dog", "Hills", null));
        var heidi = transaction.execute(status -> actors.upsertRemote(new RemoteActorProfile(
                uri, "heidi", host, URI.create(uri + "/inbox"), null, null, null, null, null, profile)));

        mockMvc.perform(get("/api/v1/accounts/" + heidi.id()))
                .andExpect(jsonPath("$.avatar_description").value("A dog"))
                .andExpect(jsonPath("$.header_description").value(""));
        assertThat(jdbc.sql("SELECT header_description IS NULL FROM profile WHERE actor_id = :id")
                .param("id", heidi.id()).query(Boolean.class).single()).isTrue();
    }

    @Test
    void changingOnlyTheBackgroundIsAProfileUpdate() throws Exception {
        var alice = account("alice");
        mockMvc.perform(withToken(patch(UPDATE)).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("display_name", "Before"))
                .andExpect(status().isOk());
        var updatedAt = requireNonNull(profiles.find(alice.id()).updatedAt());
        events.clear();

        var background = uploadBackground(TestImages.png(30, 30));

        assertThat(events.stream(ProfileUpdated.class)).hasSize(1);
        assertThat(profiles.find(alice.id()).updatedAt()).isAfter(updatedAt);
        mockMvc.perform(get("/users/alice").accept("application/activity+json"))
                .andExpect(jsonPath("$.backgroundUrl.type").value("Image"))
                .andExpect(jsonPath("$.backgroundUrl.mediaType").value("image/webp"))
                .andExpect(jsonPath("$.backgroundUrl.url").value(background))
                .andExpect(jsonPath("$['@context'][2].sharkey").value("https://joinsharkey.org/ns#"))
                .andExpect(jsonPath("$['@context'][2].backgroundUrl").value("sharkey:backgroundUrl"));

        // A form sends everything each time, and saving it unchanged still isn't an update.
        events.clear();
        mockMvc.perform(withToken(patch(UPDATE)).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("display_name", "Before"))
                .andExpect(status().isOk());
        assertThat(events.stream(ProfileUpdated.class)).isEmpty();

        mockMvc.perform(withToken(patch(UPDATE)).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("pleroma_background_image", ""))
                .andExpect(status().isOk());
        assertThat(events.stream(ProfileUpdated.class)).hasSize(1);
        mockMvc.perform(get("/users/alice").accept("application/activity+json"))
                .andExpect(jsonPath("$.backgroundUrl").doesNotExist());
    }

    @Test
    void showsTheBackgroundOfAnAccountOnAnotherServerAndReplacesItWhenItChanges() throws Exception {
        var host = "r" + UUID.randomUUID() + ".test";
        var uri = URI.create("https://" + host + "/users/frank");
        var first = URI.create("https://media." + host + "/first.png");
        var second = URI.create("https://media." + host + "/second.png");
        var frank = transaction.execute(status -> actors.upsertRemote(new RemoteActorProfile(
                uri, "frank", host, URI.create(uri + "/inbox"), null, null, null, null, null, withBackground(first))));
        var proxy = "https://profiles.example/media_proxy/accounts/" + frank.id() + "/background";

        // Not downloaded yet, so it's the proxy, which downloads it.
        mockMvc.perform(get("/api/v1/accounts/" + frank.id()))
                .andExpect(jsonPath("$.pleroma.background_image").value(proxy));
        assertThat(profiles.findImageToDownload(frank.id(), ProfileImage.Slot.BACKGROUND)).contains(first);
        assertThat(profiles.cacheRemoteImage(frank.id(), ProfileImage.Slot.BACKGROUND, first, TestImages.png(64, 32)))
                .isTrue();
        var copy = JsonPath.<String>read(mockMvc.perform(get("/api/v1/accounts/" + frank.id()))
                .andReturn().getResponse().getContentAsString(), "$.pleroma.background_image");
        assertThat(copy).startsWith("https://profiles.example/media/");
        mockMvc.perform(get(URI.create(copy).getPath())).andExpect(status().isOk());

        transaction.executeWithoutResult(status -> profiles.replaceRemote(frank.id(), withBackground(second)));

        mockMvc.perform(get("/api/v1/accounts/" + frank.id()))
                .andExpect(jsonPath("$.pleroma.background_image").value(proxy));
        mockMvc.perform(get(URI.create(copy).getPath())).andExpect(status().isNotFound());
        assertThat(profiles.findImageToDownload(frank.id(), ProfileImage.Slot.BACKGROUND)).contains(second);
    }

    @Test
    void anOldCopyOfAnAccountOnAnotherServersBackgroundIsRemoved() throws Exception {
        var host = "r" + UUID.randomUUID() + ".test";
        var uri = URI.create("https://" + host + "/users/grace");
        var background = URI.create("https://media." + host + "/background.png");
        var grace = transaction.execute(status -> actors.upsertRemote(new RemoteActorProfile(
                uri, "grace", host, URI.create(uri + "/inbox"), null, null, null, null, null, withBackground(background))));
        assertThat(profiles.cacheRemoteImage(grace.id(), ProfileImage.Slot.BACKGROUND, background, TestImages.png(64, 32)))
                .isTrue();
        jdbc.sql("UPDATE profile SET background_cached_at = now() - interval '31 days' WHERE actor_id = :id")
                .param("id", grace.id()).update();

        profiles.pruneRemoteImages(Instant.now().minus(Duration.ofDays(30)));

        mockMvc.perform(get("/api/v1/accounts/" + grace.id()))
                .andExpect(jsonPath("$.pleroma.background_image")
                        .value("https://profiles.example/media_proxy/accounts/" + grace.id() + "/background"));
        assertThat(profiles.findImageToDownload(grace.id(), ProfileImage.Slot.BACKGROUND)).contains(background);
    }

    private static RemoteProfile withBackground(URI background) {
        return new RemoteProfile("", "", "", null, null, background, List.of(), false, false, false, false, false, false,
                null, null, List.of(), null);
    }

    @Test
    void removingAProfileRemovesItsBackground() throws Exception {
        var erin = account("erin");
        profiles.update(erin.id(), ProfileChange.NONE.withBackground(ProfileChange.Image.upload(TestImages.png(20, 20))));
        var path = requireNonNull(requireNonNull(profiles.find(erin.id()).background()).path());
        mockMvc.perform(get(path)).andExpect(status().isOk());

        profiles.removeAll(erin.id());

        mockMvc.perform(get(path)).andExpect(status().isNotFound());
    }

    @Test
    void anAnimatedAvatarHasAStillVersion() throws Exception {
        var gif = TestImages.animatedGif(3, 40, 40);

        mockMvc.perform(withToken(multipart(HttpMethod.PATCH, UPDATE).file(new MockMultipartFile("avatar", "a.gif", "image/gif", gif))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.avatar").value(endsWith(".webp")))
                .andExpect(jsonPath("$.avatar_static").value(endsWith(".webp")))
                .andExpect(result -> {
                    var body = result.getResponse().getContentAsString();
                    assertThat((String) JsonPath.read(body, "$.avatar")).isNotEqualTo(JsonPath.read(body, "$.avatar_static"));
                });
    }

    @Test
    void refusesWhatCantBeAnImage() throws Exception {
        mockMvc.perform(withToken(multipart(HttpMethod.PATCH, UPDATE)
                        .file(new MockMultipartFile("avatar", "a.png", "image/png", "not an image".getBytes()))
                        .param("display_name", "Changed")))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error").value(containsString("Avatar")));
        mockMvc.perform(withToken(patch(UPDATE)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"avatar\":\"data:image/png;base64,AAAA\"}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error").value(containsString("multipart")));
        assertThat(profiles.find(account("alice").id()).displayName()).isEmpty();
    }

    /**
     * Tomcat refuses a file over the limit before it's read, which MockMvc doesn't, so this is the check after it's read.
     */
    @Test
    void refusesAnImageOrABackgroundOverTheLimit() throws Exception {
        mockMvc.perform(withToken(multipart(HttpMethod.PATCH, UPDATE)
                        .file(new MockMultipartFile("header", "h.png", "image/png", new byte[300 * 1024]))))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error").value(containsString("larger than")));
        mockMvc.perform(withToken(multipart(HttpMethod.PATCH, UPDATE)
                        .file(new MockMultipartFile("pleroma_background_image", "b.png", "image/png", new byte[300 * 1024]))))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error").value(containsString("Background")));
    }

    @Test
    void theInstanceSaysHowManyFieldsThereCanBe() throws Exception {
        mockMvc.perform(get("/api/v1/instance"))
                .andExpect(jsonPath("$.configuration.accounts.max_profile_fields").value(2));
    }

    // Pages and documents

    // Accounts on other servers

    @Test
    void showsTheProfileOfAnAccountOnAnotherServer() throws Exception {
        var host = "r" + UUID.randomUUID() + ".test";
        var uri = URI.create("https://" + host + "/users/bob");
        var avatar = URI.create("https://media." + host + "/avatar.png");
        var header = URI.create("https://media." + host + "/header.png");
        var profile = new RemoteProfile(
                "Bob :blob:", "Hello", "<p>Hello</p>", avatar, header,
                List.of(new RemoteProfile.Field("Site", "bob.test", "<a href=\"https://bob.test\">bob.test</a>")),
                true, false, false, true, false, false, Instant.parse("2020-03-04T05:06:07Z"), URI.create("https://" + host + "/@bob"));
        var bob = transaction.execute(status -> {
            var stored = actors.upsertRemote(new RemoteActorProfile(uri, "bob", host, URI.create(uri + "/inbox"), null,
                    null, null, null, null, profile));
            var ids = emojis.storeRemote(host, List.of(
                    new RemoteEmoji("blob", null, URI.create("https://media." + host + "/blob.png"), null),
                    new RemoteEmoji("unused", null, URI.create("https://media." + host + "/unused.png"), null)));
            emojis.replaceForRemoteProfile(stored.id(), ids.values());
            return stored;
        });
        assertThat(profiles.cacheRemoteImage(bob.id(), ProfileImage.Slot.HEADER, header, TestImages.png(64, 32))).isTrue();

        mockMvc.perform(get("/api/v1/accounts/" + bob.id()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.acct").value("bob@" + host))
                .andExpect(jsonPath("$.fqn").value("bob@" + host))
                .andExpect(jsonPath("$.display_name").value("Bob :blob:"))
                .andExpect(jsonPath("$.note").value("<p>Hello</p>"))
                .andExpect(jsonPath("$.locked").value(true))
                .andExpect(jsonPath("$.bot").value(true))
                .andExpect(jsonPath("$.group").value(false))
                .andExpect(jsonPath("$.created_at").value("2020-03-04T00:00:00Z"))
                .andExpect(jsonPath("$.url").value("https://" + host + "/@bob"))
                .andExpect(jsonPath("$.uri").value(uri.toString()))
                // Not downloaded yet, so it's the proxy, which downloads it.
                .andExpect(jsonPath("$.avatar").value("https://profiles.example/media_proxy/accounts/" + bob.id() + "/avatar"))
                .andExpect(jsonPath("$.avatar_static")
                        .value("https://profiles.example/media_proxy/accounts/" + bob.id() + "/avatar/static"))
                .andExpect(jsonPath("$.header").value(startsWith("https://profiles.example/media/")))
                .andExpect(jsonPath("$.fields", hasSize(1)))
                .andExpect(jsonPath("$.fields[0].value").value("<a href=\"https://bob.test\">bob.test</a>"))
                .andExpect(jsonPath("$.fields[0].verified_at").isEmpty())
                .andExpect(jsonPath("$.emojis", hasSize(1)))
                .andExpect(jsonPath("$.emojis[0].shortcode").value("blob"))
                .andExpect(jsonPath("$.pleroma.background_image").isEmpty());
    }

    @Test
    void anOldCopyOfAnAccountOnAnotherServersAvatarIsRemovedAndDownloadedAgainLater() throws Exception {
        var host = "r" + UUID.randomUUID() + ".test";
        var uri = URI.create("https://" + host + "/users/carol");
        var avatar = URI.create("https://media." + host + "/avatar.png");
        var header = URI.create("https://media." + host + "/header.png");
        var profile = new RemoteProfile("Carol", "", "", avatar, header, List.of(), false, false, false, false, false, false, null,
                null);
        var carol = transaction.execute(status -> actors.upsertRemote(new RemoteActorProfile(
                uri, "carol", host, URI.create(uri + "/inbox"), null, null, null, null, null, profile)));
        assertThat(profiles.cacheRemoteImage(carol.id(), ProfileImage.Slot.AVATAR, avatar, TestImages.png(64, 64))).isTrue();
        assertThat(profiles.cacheRemoteImage(carol.id(), ProfileImage.Slot.HEADER, header, TestImages.png(64, 32))).isTrue();
        var copy = JsonPath.<String>read(mockMvc.perform(get("/api/v1/accounts/" + carol.id()))
                .andReturn().getResponse().getContentAsString(), "$.avatar");
        assertThat(copy).startsWith("https://profiles.example/media/");
        jdbc.sql("UPDATE profile SET avatar_cached_at = now() - interval '31 days' WHERE actor_id = :id")
                .param("id", carol.id()).update();

        profiles.pruneRemoteImages(Instant.now().minus(Duration.ofDays(30)));

        mockMvc.perform(get("/api/v1/accounts/" + carol.id()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.avatar").value("https://profiles.example/media_proxy/accounts/" + carol.id() + "/avatar"))
                .andExpect(jsonPath("$.avatar_static")
                        .value("https://profiles.example/media_proxy/accounts/" + carol.id() + "/avatar/static"))
                .andExpect(jsonPath("$.header").value(startsWith("https://profiles.example/media/")));
        mockMvc.perform(get(URI.create(copy).getPath())).andExpect(status().isNotFound());
        assertThat(profiles.findImageToDownload(carol.id(), ProfileImage.Slot.AVATAR)).contains(avatar);
        assertThat(profiles.findImageToDownload(carol.id(), ProfileImage.Slot.HEADER)).isEmpty();
    }

    @Test
    void aNewAvatarOfAnAccountOnAnotherServerIsKeptForTheWholeRetention() throws Exception {
        var host = "r" + UUID.randomUUID() + ".test";
        var uri = URI.create("https://" + host + "/users/dave");
        var first = URI.create("https://media." + host + "/first.png");
        var second = URI.create("https://media." + host + "/second.png");
        var dave = transaction.execute(status -> actors.upsertRemote(new RemoteActorProfile(
                uri, "dave", host, URI.create(uri + "/inbox"), null, null, null, null, null, remoteProfile(first))));
        assertThat(profiles.cacheRemoteImage(dave.id(), ProfileImage.Slot.AVATAR, first, TestImages.png(64, 64))).isTrue();
        jdbc.sql("UPDATE profile SET avatar_cached_at = now() - interval '31 days' WHERE actor_id = :id")
                .param("id", dave.id()).update();

        transaction.executeWithoutResult(status -> profiles.replaceRemote(dave.id(), remoteProfile(first)));
        assertThat(avatarCachedAt(dave.id()).orElseThrow()).isBefore(Instant.now().minus(Duration.ofDays(30)));

        transaction.executeWithoutResult(status -> profiles.replaceRemote(dave.id(), remoteProfile(second)));
        assertThat(avatarCachedAt(dave.id())).isEmpty();

        assertThat(profiles.cacheRemoteImage(dave.id(), ProfileImage.Slot.AVATAR, second, TestImages.png(32, 32))).isTrue();
        profiles.pruneRemoteImages(Instant.now().minus(Duration.ofDays(30)));
        assertThat(avatarCachedAt(dave.id()).orElseThrow()).isAfter(Instant.now().minus(Duration.ofMinutes(1)));
        assertThat(profiles.findImageToDownload(dave.id(), ProfileImage.Slot.AVATAR)).isEmpty();
    }

    private static RemoteProfile remoteProfile(URI avatar) {
        return new RemoteProfile("Dave", "", "", avatar, null, List.of(), false, false, false, false, false, false, null, null);
    }

    private Optional<Instant> avatarCachedAt(UUID actorId) {
        return jdbc.sql("SELECT avatar_cached_at FROM profile WHERE actor_id = :id")
                .param("id", actorId)
                .query(OffsetDateTime.class)
                .optional()
                .map(OffsetDateTime::toInstant);
    }

    @Test
    void anAccountOnAnotherServerWithNoNameShowsItsUsername() throws Exception {
        var host = "r" + UUID.randomUUID() + ".test";
        var uri = URI.create("https://" + host + "/users/bob");
        var bob = actors.upsertRemote(new RemoteActorProfile(uri, "bob", host, URI.create(uri + "/inbox"), null, null, null));

        mockMvc.perform(get("/api/v1/accounts/" + bob.id()))
                .andExpect(jsonPath("$.display_name").value("bob"))
                .andExpect(jsonPath("$.note").value(""))
                .andExpect(jsonPath("$.avatar").value(endsWith("/images/missing.png")))
                .andExpect(jsonPath("$.url").value(uri.toString()));
    }

    @Test
    void showsTheProfileOnItsPageAndInItsActorDocument() throws Exception {
        mockMvc.perform(withToken(patch(UPDATE)).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("display_name", "Alice <b>")
                        .param("note", "<script>x</script>")
                        .param("fields_attributes[0][name]", "Site")
                        .param("fields_attributes[0][value]", "https://alice.example"))
                .andExpect(status().isOk());
        uploadAvatar(TestImages.png(10, 10));

        mockMvc.perform(get("/users/alice").accept(MediaType.TEXT_HTML))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Alice &lt;b&gt;")))
                .andExpect(content().string(containsString("&lt;script&gt;x&lt;/script&gt;")))
                .andExpect(content().string(not(containsString("<script>x"))))
                .andExpect(content().string(containsString("rel=\"me nofollow noopener noreferrer\"")))
                .andExpect(content().string(containsString("/media/")));

        mockMvc.perform(get("/users/alice").accept("application/activity+json"))
                .andExpect(jsonPath("$.name").value("Alice <b>"))
                .andExpect(jsonPath("$.summary").value("<p>&lt;script&gt;x&lt;/script&gt;</p>"))
                .andExpect(jsonPath("$.icon.type").value("Image"))
                .andExpect(jsonPath("$.icon.mediaType").value("image/webp"))
                .andExpect(jsonPath("$.image").doesNotExist())
                .andExpect(jsonPath("$.attachment[0].type").value("PropertyValue"))
                .andExpect(jsonPath("$.attachment[0].name").value("Site"))
                .andExpect(jsonPath("$['@context'][2].PropertyValue").value("schema:PropertyValue"))
                .andExpect(jsonPath("$.published").exists())
                .andExpect(jsonPath("$.updated").exists());
    }

    @Test
    void aSuspendedAccountsDocumentLeavesOutItsProfile() throws Exception {
        var carol = account("carol");
        profiles.update(carol.id(), ProfileChange.NONE.withDisplayName("Carol").withNote("Bio").withIndexable(true)
                .withDiscoverable(true).withBot(true).withCat(true));
        actors.suspend(carol.id());
        try {
            mockMvc.perform(get("/users/carol").accept("application/activity+json"))
                    .andExpect(jsonPath("$.suspended").value(true))
                    .andExpect(jsonPath("$.type").value("Person"))
                    .andExpect(jsonPath("$.name").doesNotExist())
                    .andExpect(jsonPath("$.summary").doesNotExist())
                    .andExpect(jsonPath("$.indexable").doesNotExist())
                    .andExpect(jsonPath("$.discoverable").doesNotExist())
                    .andExpect(jsonPath("$.isCat").doesNotExist());
        } finally {
            actors.unsuspend(carol.id());
        }
    }

    // The settings page

    @Test
    void changesTheProfileFromTheSettingsPage() throws Exception {
        var session = TestOAuth.logIn(mockMvc, "alice", PASSWORD);

        mockMvc.perform(get("/settings").session(session))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("name=\"displayName\"")))
                .andExpect(content().string(containsString("Fields (up to 2)")));

        mockMvc.perform(multipart("/settings").file(new MockMultipartFile("avatar", "a.png", "image/png", TestImages.png(20, 20)))
                        .session(session).with(csrf())
                        .param("displayName", "Alice, from the page")
                        .param("note", "Bio")
                        .param("fieldName", "Site", "")
                        .param("fieldValue", "https://a.example, with a comma", ""))
                .andExpect(redirectedUrl("/settings?saved"));

        var profile = profiles.find(account("alice").id());
        assertThat(profile.displayName()).isEqualTo("Alice, from the page");
        assertThat(profile.fields()).hasSize(1);
        assertThat(profile.fields().getFirst().value()).isEqualTo("https://a.example, with a comma");
        assertThat(profile.avatar()).isNotNull();

        mockMvc.perform(post("/settings").session(session).with(csrf()).param("removeAvatar", "true"))
                .andExpect(redirectedUrl("/settings?saved"));
        assertThat(profiles.find(account("alice").id()).avatar()).isNull();
        assertThat(profiles.find(account("alice").id()).displayName()).isEqualTo("Alice, from the page");
    }

    @Test
    void removesEveryFieldFromTheSettingsPage() throws Exception {
        var session = TestOAuth.logIn(mockMvc, "alice", PASSWORD);
        mockMvc.perform(post("/settings").session(session).with(csrf())
                        .param("fields", "true")
                        .param("fieldName", "Site")
                        .param("fieldValue", "https://a.example"))
                .andExpect(redirectedUrl("/settings?saved"));
        // A saved field and one blank row, up to the limit of two, for browsers without the page's script.
        mockMvc.perform(get("/settings").session(session))
                .andExpect(content().string(containsString("value=\"Site\"")))
                .andExpect(content().string(containsString("Field name 2")))
                .andExpect(content().string(containsString("data-blank")))
                .andExpect(content().string(containsString("src=\"/js/settings-")));

        // With every row removed, the page sends no names or values, only that it showed fields.
        mockMvc.perform(post("/settings").session(session).with(csrf()).param("fields", "true"))
                .andExpect(redirectedUrl("/settings?saved"));
        assertThat(profiles.find(account("alice").id()).fields()).isEmpty();

        mockMvc.perform(get("/js/settings.js")).andExpect(status().isOk());
    }

    @Test
    void setsTheBackgroundFromTheSettingsPageAndShowsItOnTheProfilePage() throws Exception {
        var session = TestOAuth.logIn(mockMvc, "alice", PASSWORD);
        mockMvc.perform(get("/settings").session(session))
                .andExpect(content().string(containsString("name=\"background\"")));

        mockMvc.perform(multipart("/settings")
                        .file(new MockMultipartFile("background", "b.png", "image/png", TestImages.png(40, 20)))
                        .session(session).with(csrf()))
                .andExpect(redirectedUrl("/settings?saved"));
        var background = profiles.find(account("alice").id()).background();
        assertThat(background).isNotNull();
        mockMvc.perform(get("/settings").session(session))
                .andExpect(content().string(containsString("name=\"removeBackground\"")));
        var backgroundStyle = "background-image: url(&#39;https://profiles.example"
                + requireNonNull(requireNonNull(background).path()) + "&#39;)";
        mockMvc.perform(get("/users/alice").accept(MediaType.TEXT_HTML))
                .andExpect(content().string(containsString(backgroundStyle)));
        var post = statuses.create(account("alice").id(),
                new NewStatus("over the background", null, null, Visibility.PUBLIC, false, null));
        var postPath = "/users/alice/statuses/" + post.id();
        mockMvc.perform(get(postPath).accept(MediaType.TEXT_HTML))
                .andExpect(content().string(containsString(backgroundStyle)));

        mockMvc.perform(post("/settings").session(session).with(csrf()).param("removeBackground", "true"))
                .andExpect(redirectedUrl("/settings?saved"));
        assertThat(profiles.find(account("alice").id()).background()).isNull();
        mockMvc.perform(get("/users/alice").accept(MediaType.TEXT_HTML))
                .andExpect(content().string(not(containsString("background-image"))));
        mockMvc.perform(get(postPath).accept(MediaType.TEXT_HTML))
                .andExpect(content().string(not(containsString("background-image"))));
    }

    @Test
    void describesImagesFromTheSettingsPage() throws Exception {
        var session = TestOAuth.logIn(mockMvc, "alice", PASSWORD);
        mockMvc.perform(get("/settings").session(session))
                .andExpect(content().string(containsString("name=\"avatarDescription\"")))
                .andExpect(content().string(containsString("name=\"backgroundDescription\"")));

        mockMvc.perform(multipart("/settings").file(new MockMultipartFile("avatar", "a.png", "image/png", TestImages.png(20, 20)))
                        .session(session).with(csrf())
                        .param("avatarDescription", "A cat")
                        .param("headerDescription", "No header"))
                .andExpect(redirectedUrl("/settings?saved"));

        var profile = profiles.find(account("alice").id());
        assertThat(requireNonNull(profile.avatar()).description()).isEqualTo("A cat");
        assertThat(profile.header()).isNull();
        mockMvc.perform(get("/settings").session(session))
                .andExpect(content().string(containsString("alt=\"A cat\"")))
                .andExpect(content().string(containsString(">A cat</textarea>")));

        mockMvc.perform(post("/settings").session(session).with(csrf())
                        .param("avatarDescription", "x".repeat(ImageDescriptions.MAX_LENGTH + 1)))
                .andExpect(status().isUnprocessableContent())
                .andExpect(content().string(containsString("Avatar description is too long")))
                .andExpect(content().string(containsString(">" + "x".repeat(ImageDescriptions.MAX_LENGTH + 1) + "</textarea>")));
        assertThat(requireNonNull(profiles.find(account("alice").id()).avatar()).description()).isEqualTo("A cat");
    }

    @Test
    void theSettingsPageShowsWhatsWrongAndKeepsWhatWasTyped() throws Exception {
        var session = TestOAuth.logIn(mockMvc, "alice", PASSWORD);

        mockMvc.perform(post("/settings").session(session).with(csrf())
                        .param("displayName", "Typed")
                        .param("note", "x".repeat(ProfileService.MAX_NOTE + 1)))
                .andExpect(status().isUnprocessableContent())
                .andExpect(content().string(containsString("Bio is too long")))
                .andExpect(content().string(containsString("value=\"Typed\"")));
        assertThat(profiles.find(account("alice").id()).displayName()).isEmpty();
    }

    // App settings

    @Test
    void pleromaFeCanOpenSettingsBeforeItHasSavedAnyMuteFilters() throws Exception {
        var other = "Bearer " + token("feuser");
        var app = TestOAuth.registerApp(mockMvc, "PleromaFE", null, "read write");
        var session = TestOAuth.logIn(mockMvc, "feuser", PASSWORD);
        var bearer = "Bearer " + TestOAuth.userToken(mockMvc, app, session, "read write");
        var fe = "$.pleroma.settings_store.pleroma-fe";
        var simple = fe + ".prefsStorage.simple";
        mockMvc.perform(get(VERIFY).header("Authorization", bearer))
                .andExpect(jsonPath(fe + "._version").value(2))
                .andExpect(jsonPath(fe + "._timestamp").value(1))
                .andExpect(jsonPath(simple + ".muteFilters").value(anEmptyMap()));
        mockMvc.perform(get(VERIFY).header("Authorization", other))
                .andExpect(jsonPath("$.pleroma.settings_store").value(anEmptyMap()));

        updateSettings(bearer, """
                {"pleroma-fe":{"_version":2,"_timestamp":123,"prefsStorage":{"simple":{"theme":"dark"}}}}""")
                .andExpect(status().isOk());
        mockMvc.perform(get(VERIFY).header("Authorization", bearer))
                .andExpect(jsonPath(fe + "._timestamp").value(123))
                .andExpect(jsonPath(simple + ".theme").value("dark"))
                .andExpect(jsonPath(simple + ".muteFilters").value(anEmptyMap()));
        mockMvc.perform(get(VERIFY).header("Authorization", other))
                .andExpect(jsonPath(simple + ".muteFilters").doesNotExist());

        updateSettings(bearer, """
                {"pleroma-fe":{"_version":2,"_timestamp":124,"prefsStorage":{"simple":{"muteFilters":{"a":{}}}}}}""")
                .andExpect(status().isOk());
        mockMvc.perform(get(VERIFY).header("Authorization", bearer))
                .andExpect(jsonPath(simple + ".muteFilters.a").value(anEmptyMap()));
    }

    @Test
    void keepsEachAppsSettingsAndShowsThemOnlyToTheAccount() throws Exception {
        var bearer = "Bearer " + token("settings");
        mockMvc.perform(get(VERIFY).header("Authorization", bearer))
                .andExpect(jsonPath("$.pleroma.settings_store").value(anEmptyMap()));

        // PostgreSQL's JSONB would refuse the NUL.
        updateSettings(bearer, """
                {"pleroma-fe": {"_timestamp": 1, "prefsStorage": {"muted": "a\\u0000b"}}, "user_highlight": {"a": [1, null]}}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pleroma.settings_store.pleroma-fe._timestamp").value(1));
        updateSettings(bearer, "{\"pleroma-fe\": {\"_timestamp\": 2, \"prefsStorage\": {\"muted\": \"a\\u0000b\"}}}")
                .andExpect(status().isOk());
        mockMvc.perform(get(VERIFY).header("Authorization", bearer))
                .andExpect(jsonPath("$.pleroma.settings_store.pleroma-fe._timestamp").value(2))
                .andExpect(jsonPath("$.pleroma.settings_store.pleroma-fe.prefsStorage.muted").value("a\0b"))
                .andExpect(jsonPath("$.pleroma.settings_store.user_highlight.a", hasSize(2)));

        var id = account("settings").id();
        for (var request : List.of(get("/api/v1/accounts/" + id), get("/api/v1/accounts/" + id).header("Authorization", bearer))) {
            mockMvc.perform(request).andExpect(status().isOk())
                    .andExpect(jsonPath("$.pleroma.settings_store").doesNotExist());
        }
        var identityOnly = TestOAuth.userToken(mockMvc, "settings", PASSWORD, "profile");
        mockMvc.perform(get(VERIFY).header("Authorization", "Bearer " + identityOnly))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pleroma.settings_store").doesNotExist());

        updateSettings(bearer, "{\"pleroma-fe\": null}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pleroma.settings_store.pleroma-fe").doesNotExist())
                .andExpect(jsonPath("$.pleroma.settings_store.user_highlight").exists());
    }

    @Test
    void refusesAppSettingsThatAreTooLargeOrNotAnObjectWithoutChangingAnything() throws Exception {
        var bearer = "Bearer " + token("settingslimit");
        // Larger than other bodies to this endpoint need to be, as pleroma-fe's can get.
        updateSettings(bearer, "{\"first\": \"" + "x".repeat(200 * 1024) + "\"}").andExpect(status().isOk());

        var second = "{\"second\": \"" + "x".repeat(60 * 1024) + "\"}";
        for (var settings : List.of(second, "\"text\"", "[]")) {
            mockMvc.perform(patch(UPDATE).header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"display_name\": \"Changed\", \"pleroma_settings_store\": " + settings + "}"))
                    .andExpect(status().isUnprocessableContent());
        }
        mockMvc.perform(patch(UPDATE).header("Authorization", bearer)
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("pleroma_settings_store", "{}"))
                .andExpect(status().isUnprocessableContent());
        mockMvc.perform(get(VERIFY).header("Authorization", bearer))
                .andExpect(jsonPath("$.display_name").value(""))
                .andExpect(jsonPath("$.pleroma.settings_store.second").doesNotExist());
    }

    /**
     * Settings as deep as a request can be would be too deep for the response, so the account could no longer be loaded.
     */
    @Test
    void refusesAppSettingsThatAreNestedTooDeeplyToShow() throws Exception {
        var bearer = "Bearer " + token("settingsdepth");
        updateSettings(bearer, "{\"app\": " + "[".repeat(100) + "]".repeat(100) + "}").andExpect(status().isOk());
        for (var depth : List.of(101, 498)) {
            updateSettings(bearer, "{\"deep\": " + "[".repeat(depth) + "]".repeat(depth) + "}")
                    .andExpect(status().isUnprocessableContent());
        }
        mockMvc.perform(get(VERIFY).header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pleroma.settings_store.app").exists())
                .andExpect(jsonPath("$.pleroma.settings_store.deep").doesNotExist());
    }

    private ResultActions updateSettings(String bearer, String settings) throws Exception {
        return mockMvc.perform(patch(UPDATE).header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
                .content("{\"pleroma_settings_store\": " + settings + "}"));
    }

    private String uploadAvatar(byte[] image) throws Exception {
        var body = mockMvc.perform(withToken(multipart(HttpMethod.PATCH, UPDATE)
                        .file(new MockMultipartFile("avatar", "a.png", "image/png", image))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.avatar");
    }

    private String uploadBackground(byte[] image) throws Exception {
        var body = mockMvc.perform(withToken(multipart(HttpMethod.PATCH, UPDATE)
                        .file(new MockMultipartFile("pleroma_background_image", "b.png", "image/png", image))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.pleroma.background_image");
    }

    private Actor account(String username) throws Exception {
        if (actors.findLocalByUsername(username).isEmpty()) {
            token(username);
        }
        return actors.findLocalByUsername(username).orElseThrow();
    }

    private <B extends AbstractMockHttpServletRequestBuilder<B>> B withToken(B request) throws Exception {
        return request.header("Authorization", "Bearer " + token("alice"));
    }

    private String token(String username) throws Exception {
        var cached = TOKENS.get(username);
        if (cached != null) {
            return cached;
        }
        mockMvc.perform(post("/signup").with(csrf())
                        .param("invite", TestAccounts.invite(jdbc))
                        .param("username", username)
                        .param("password", PASSWORD)
                        .param("confirmPassword", PASSWORD))
                .andExpect(status().is3xxRedirection());
        var token = TestOAuth.userToken(mockMvc, username, PASSWORD, "read write");
        TOKENS.put(username, token);
        return token;
    }
}
