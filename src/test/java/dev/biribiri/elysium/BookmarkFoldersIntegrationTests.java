package dev.biribiri.elysium;

import com.jayway.jsonpath.JsonPath;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.content.BookmarkFolders;
import dev.biribiri.elysium.content.CustomEmojis;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.nullValue;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = "elysium.instance.base-url=https://elysium.example")
@AutoConfigureMockMvc
class BookmarkFoldersIntegrationTests {

    private static final String PASSWORD = "correct horse battery staple";
    private static final String FOLDERS = "/api/v1/pleroma/bookmark_folders";
    private static final String BOOKMARKS = "/api/v1/bookmarks";
    private static final Pattern NEXT = Pattern.compile("<[^>]*[?&]max_id=([^&>]+)[^>]*>; rel=\"next\"");

    /**
     * Logging in is slow because of Argon2, so each token is only created once.
     */
    private static final Map<String, String> TOKENS = new HashMap<>();

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcClient jdbc;
    @Autowired
    private ActorService actors;
    @Autowired
    private CustomEmojis emojis;

    @BeforeEach
    void setUp() throws Exception {
        TestAccounts.makeSureAnAccountExists(actors);
        jdbc.sql("DELETE FROM status").update();
        jdbc.sql("DELETE FROM bookmark_folder").update();
    }

    @Test
    void createsListsChangesAndDeletesFolders() throws Exception {
        var art = folder(alice(), "{\"name\": \" Art \", \"emoji\": \"\"}");
        var cats = folder(alice(), "{\"name\": \"Cats\", \"emoji\": \"\u2764\"}");

        list(alice(), FOLDERS)
                .andExpect(jsonPath("$[*].id", contains(art, cats)))
                .andExpect(jsonPath("$[0].name").value("Art"))
                .andExpect(jsonPath("$[0].emoji").value(nullValue()))
                .andExpect(jsonPath("$[0].emoji_url").value(nullValue()))
                .andExpect(jsonPath("$[1].emoji").value("\u2764\ufe0f"));
        list(bob(), FOLDERS).andExpect(jsonPath("$", empty()));

        change(alice(), cats, "{\"name\": \"Dogs\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Dogs"))
                .andExpect(jsonPath("$.emoji").value("\u2764\ufe0f"));
        change(alice(), cats, "{\"name\": null, \"emoji\": null}").andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Dogs"))
                .andExpect(jsonPath("$.emoji").value(nullValue()));

        mockMvc.perform(withToken(delete(FOLDERS + "/" + cats), alice())).andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(cats)).andExpect(jsonPath("$.name").value("Dogs"));
        mockMvc.perform(withToken(delete(FOLDERS + "/" + cats), alice())).andExpect(status().isNotFound());
        list(alice(), FOLDERS).andExpect(jsonPath("$[*].id", contains(art)));
    }

    @Test
    void aFolderCanHaveACustomEmojiUntilItsRemoved() throws Exception {
        var emoji = emojis.addLocal("folder_blob", TestImages.png(64, 64), null);
        folder(alice(), "{\"name\": \"Blobs\", \"emoji\": \":folder_blob:\"}");

        list(alice(), FOLDERS).andExpect(jsonPath("$[0].emoji").value(":folder_blob:"))
                .andExpect(jsonPath("$[0].emoji_url").value(startsWith("https://elysium.example/")));
        emojis.deleteLocal(emoji.id());
        list(alice(), FOLDERS).andExpect(jsonPath("$[0].name").value("Blobs"))
                .andExpect(jsonPath("$[0].emoji").value(nullValue()))
                .andExpect(jsonPath("$[0].emoji_url").value(nullValue()));
    }

    @Test
    void refusesInvalidFolders() throws Exception {
        var art = folder(alice(), "{\"name\": \"Art\"}");
        var cats = folder(alice(), "{\"name\": \"Cats\"}");

        for (var body : new String[]{"{}", "{\"name\": \" \"}", "{\"name\": \"Art\"}", "{\"name\": 1}",
                "{\"name\": \"a\\u0000b\"}", "{\"name\": \"" + "a".repeat(256) + "\"}",
                "{\"name\": \"New\", \"emoji\": \"text\"}", "{\"name\": \"New\", \"emoji\": \":no_such_emoji:\"}"}) {
            create(alice(), body).andExpect(status().isUnprocessableContent());
        }
        change(alice(), cats, "{\"name\": \"\"}").andExpect(status().isUnprocessableContent());
        change(alice(), cats, "{\"name\": \"Art\"}").andExpect(status().isUnprocessableContent());
        // Its own name isn't taken.
        change(alice(), art, "{\"name\": \"Art\"}").andExpect(status().isOk());
        folder(alice(), "{\"name\": \"" + "\ud83d\ude00".repeat(255) + "\"}");
        // Another user can have a folder with the same name.
        folder(bob(), "{\"name\": \"Art\"}");
    }

    @Test
    void limitsHowManyFoldersAUserHas() throws Exception {
        for (var i = 0; i < BookmarkFolders.MAX_FOLDERS; i++) {
            folder(alice(), "{\"name\": \"Folder " + i + "\"}");
        }
        create(alice(), "{\"name\": \"One more\"}").andExpect(status().isUnprocessableContent());
        folder(bob(), "{\"name\": \"First\"}");
    }

    @Test
    void needsTheScopesAndAUserAndTheUsersOwnFolder() throws Exception {
        var art = folder(alice(), "{\"name\": \"Art\"}");
        var id = create(bob());

        create(readOnly(), "{\"name\": \"Art\"}").andExpect(status().isForbidden());
        mockMvc.perform(withToken(get(FOLDERS), token("folder_dave", "write"))).andExpect(status().isForbidden());
        mockMvc.perform(withToken(get(FOLDERS), appToken())).andExpect(status().isUnprocessableContent());

        change(bob(), art, "{\"name\": \"Mine\"}").andExpect(status().isNotFound());
        mockMvc.perform(withToken(delete(FOLDERS + "/" + art), bob())).andExpect(status().isNotFound());
        mockMvc.perform(withToken(get(BOOKMARKS + "?folder_id=" + art), bob())).andExpect(status().isNotFound());
        mockMvc.perform(withToken(get(BOOKMARKS + "?folder_id=nope"), bob())).andExpect(status().isNotFound());
        bookmark(bob(), id, "\"" + art + "\"").andExpect(status().isNotFound());
        bookmark(bob(), id, "\"nope\"").andExpect(status().isNotFound());
        list(bob(), BOOKMARKS).andExpect(jsonPath("$", empty()));
    }

    @Test
    void filesAndMovesBookmarksPrivately() throws Exception {
        var art = folder(alice(), "{\"name\": \"Art\"}");
        var cats = folder(alice(), "{\"name\": \"Cats\"}");
        var first = create(bob());
        var second = create(bob());

        bookmark(alice(), first, "\"" + art + "\"").andExpect(status().isOk())
                .andExpect(jsonPath("$.bookmarked").value(true))
                .andExpect(jsonPath("$.pleroma.bookmark_folder").value(art));
        bookmark(alice(), second).andExpect(status().isOk())
                .andExpect(jsonPath("$.pleroma.bookmark_folder").value(nullValue()));
        // As a Mastodon client would.
        bookmark(alice(), first).andExpect(jsonPath("$.pleroma.bookmark_folder").value(art));
        // Some clients label every request as JSON, even without a body or its length.
        mockMvc.perform(withToken(post("/api/v1/statuses/" + first + "/bookmark"), alice())
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pleroma.bookmark_folder").value(art));
        mockMvc.perform(withToken(get("/api/v1/statuses/" + first), bob()))
                .andExpect(jsonPath("$.pleroma.bookmark_folder").value(nullValue()));
        mockMvc.perform(get("/api/v1/statuses/" + first))
                .andExpect(jsonPath("$.pleroma.bookmark_folder").value(nullValue()));

        bookmark(alice(), first, "\"" + cats + "\"").andExpect(jsonPath("$.pleroma.bookmark_folder").value(cats));
        list(alice(), BOOKMARKS + "?folder_id=" + art).andExpect(jsonPath("$", empty()));
        list(alice(), BOOKMARKS + "?folder_id=" + cats).andExpect(jsonPath("$[*].id", contains(first)));
        list(alice(), BOOKMARKS).andExpect(jsonPath("$[*].id", contains(second, first)));

        bookmark(alice(), first, "null").andExpect(jsonPath("$.bookmarked").value(true))
                .andExpect(jsonPath("$.pleroma.bookmark_folder").value(nullValue()));
        list(alice(), BOOKMARKS + "?folder_id=" + cats).andExpect(jsonPath("$", empty()));
    }

    @Test
    void pagesThroughAFolder() throws Exception {
        var art = folder(alice(), "{\"name\": \"Art\"}");
        var first = create(bob());
        var other = create(bob());
        var last = create(bob());
        bookmark(alice(), first, "\"" + art + "\"").andExpect(status().isOk());
        bookmark(alice(), other).andExpect(status().isOk());
        bookmark(alice(), last, "\"" + art + "\"").andExpect(status().isOk());

        var page = list(alice(), BOOKMARKS + "?limit=1&folder_id=" + art).andExpect(jsonPath("$[*].id", contains(last)));
        assertThat(page.andReturn().getResponse().getHeader(HttpHeaders.LINK)).contains("folder_id=" + art);
        list(alice(), BOOKMARKS + "?limit=1&folder_id=" + art + "&max_id=" + next(page))
                .andExpect(jsonPath("$[*].id", contains(first)));
    }

    @Test
    void deletingAFolderKeepsItsBookmarks() throws Exception {
        var art = folder(alice(), "{\"name\": \"Art\"}");
        var id = create(bob());
        bookmark(alice(), id, "\"" + art + "\"").andExpect(status().isOk());

        mockMvc.perform(withToken(delete(FOLDERS + "/" + art), alice())).andExpect(status().isOk());

        list(alice(), BOOKMARKS).andExpect(jsonPath("$[*].id", contains(id)))
                .andExpect(jsonPath("$[0].bookmarked").value(true))
                .andExpect(jsonPath("$[0].pleroma.bookmark_folder").value(nullValue()));
    }

    private ResultActions create(String token, String body) throws Exception {
        return mockMvc.perform(withToken(post(FOLDERS), token).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private String folder(String token, String body) throws Exception {
        return JsonPath.read(create(token, body).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(), "$.id");
    }

    private ResultActions change(String token, String id, String body) throws Exception {
        return mockMvc.perform(withToken(patch(FOLDERS + "/" + id), token)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    /**
     * @param folder as JSON
     */
    private ResultActions bookmark(String token, String id, String folder) throws Exception {
        return mockMvc.perform(withToken(post("/api/v1/statuses/" + id + "/bookmark"), token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"folder_id\": " + folder + "}"));
    }

    private ResultActions bookmark(String token, String id) throws Exception {
        return mockMvc.perform(withToken(post("/api/v1/statuses/" + id + "/bookmark"), token));
    }

    private ResultActions list(String token, String path) throws Exception {
        return mockMvc.perform(withToken(get(path), token)).andExpect(status().isOk());
    }

    private static String next(ResultActions page) {
        var link = page.andReturn().getResponse().getHeader(HttpHeaders.LINK);
        assertThat(link).isNotNull();
        var matcher = NEXT.matcher(link);
        assertThat(matcher.find()).as(link).isTrue();
        return matcher.group(1);
    }


    private String create(String token) throws Exception {
        var body = mockMvc.perform(withToken(post("/api/v1/statuses"), token)
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("status", "Worth keeping"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.id");
    }

    private static MockHttpServletRequestBuilder withToken(MockHttpServletRequestBuilder request, String token) {
        return request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
    }

    private String alice() throws Exception {
        return token("folder_alice", "read write follow");
    }

    private String bob() throws Exception {
        return token("folder_bob", "read write follow");
    }

    private String readOnly() throws Exception {
        return token("folder_dave", "read");
    }

    private String token(String username, String scope) throws Exception {
        var key = username + " " + scope;
        var cached = TOKENS.get(key);
        if (cached != null) {
            return cached;
        }
        if (TOKENS.keySet().stream().noneMatch(existing -> existing.startsWith(username + " "))) {
            mockMvc.perform(post("/signup").with(csrf())
                            .param("invite", TestAccounts.invite(jdbc))
                            .param("username", username)
                            .param("password", PASSWORD)
                            .param("confirmPassword", PASSWORD))
                    .andExpect(status().is3xxRedirection());
        }
        var token = TestOAuth.userToken(mockMvc, username, PASSWORD, scope);
        TOKENS.put(key, token);
        return token;
    }

    private String appToken() throws Exception {
        var cached = TOKENS.get("app");
        if (cached != null) {
            return cached;
        }
        var app = TestOAuth.registerApp(mockMvc, "read write");
        var body = mockMvc.perform(post("/oauth/token")
                        .param("grant_type", "client_credentials")
                        .param("scope", "read write")
                        .param("client_id", requireNonNull(app.get("client_id")))
                        .param("client_secret", requireNonNull(app.get("client_secret"))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String token = JsonPath.read(body, "$.access_token");
        TOKENS.put("app", token);
        return token;
    }
}
