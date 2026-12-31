package dev.biribiri.elysium;

import dev.biribiri.elysium.auth.internal.OAuthScopes;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class ApiDocsIntegrationTests {
    private static final Set<String> PLEROMA_PATHS = Set.of(
            "/api/v1/notifications/destroy_multiple", "/api/v1/timelines/bubble");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JsonMapper json;

    @Test
    void servesTheOpenApiDocumentPublicly() throws Exception {
        mockMvc.perform(get("/api-docs"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.openapi").isString())
                .andExpect(jsonPath("$.paths['/api/v1/apps']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/admin/domain_blocks']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/admin/domain_blocks/{id}']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/admin/domain_allows']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/admin/domain_allows/{id}']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/admin/ip_blocks']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/admin/ip_blocks/{id}']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/admin/email_domain_blocks']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/admin/email_domain_blocks/{id}']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/admin/canonical_email_blocks']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/admin/canonical_email_blocks/{id}']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/admin/canonical_email_blocks/test']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/accounts/verify_credentials']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/preferences']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/accounts/{id}/statuses']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/statuses']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/statuses/{id}']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/timelines/public']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/timelines/bubble']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/timelines/tag/{hashtag}']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/timelines/link'].get.responses['404']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/tags/{id}']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/trends/tags'].get").exists())
                .andExpect(jsonPath("$.paths['/api/v1/trends/statuses'].get").exists())
                .andExpect(jsonPath("$.paths['/api/v1/trends/links'].get.responses['200'].headers.Link").exists())
                .andExpect(jsonPath("$.paths['/api/v1/admin/trends/tags'].get").exists())
                .andExpect(jsonPath("$.paths['/api/v1/admin/trends/statuses/{id}/approve'].post").exists())
                .andExpect(jsonPath("$.paths['/api/v1/admin/trends/links/{id}/reject'].post").exists())
                .andExpect(jsonPath("$.paths['/api/v1/instance']").exists())
                .andExpect(jsonPath("$.paths['/auth/password'].post.responses['429']").exists());
    }

    @Test
    void namesPropertiesAsTheResponsesDo() throws Exception {
        var account = "$.components.schemas.Account.properties";
        mockMvc.perform(get("/api-docs"))
                .andExpect(jsonPath(account + ".display_name").exists())
                .andExpect(jsonPath(account + ".is_cat").exists())
                .andExpect(jsonPath(account + ".displayName").doesNotExist());
    }

    @Test
    void namesRequestPropertiesAsMastodonDoes() throws Exception {
        var report = "$.components.schemas.ReportCreate.properties";
        mockMvc.perform(get("/api-docs"))
                .andExpect(jsonPath(report + ".account_id").exists())
                .andExpect(jsonPath(report + ".status_ids.type").value("array"))
                .andExpect(jsonPath(report + ".statusIds").doesNotExist());
    }

    @Test
    void documentsEveryFormatForCreatingAStatus() throws Exception {
        var content = "$.paths['/api/v1/statuses'].post.requestBody.content";
        mockMvc.perform(get("/api-docs"))
                .andExpect(jsonPath(content + "['application/json']").exists())
                .andExpect(jsonPath(content + "['application/x-www-form-urlencoded']").exists())
                .andExpect(jsonPath(content + "['multipart/form-data']").exists());
    }

    @Test
    void servesTheOpenApiDocumentAsYaml() throws Exception {
        mockMvc.perform(get("/api-docs.yaml"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("openapi:")));
    }

    @Test
    void doesNotDocumentTheJobUi() throws Exception {
        mockMvc.perform(get("/api-docs"))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("db-scheduler"))));
    }

    @Test
    void servesSwaggerUiAndItsAssetsPublicly() throws Exception {
        var location = mockMvc.perform(get("/api-docs/ui"))
                .andExpect(status().is3xxRedirection())
                .andReturn().getResponse().getRedirectedUrl();
        assertThat(location).contains("/api-docs/swagger-ui/index.html");

        mockMvc.perform(get(URI.create(location)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("swagger-ui-bundle.js")));
        mockMvc.perform(get("/api-docs/swagger-ui/swagger-ui-bundle.js")).andExpect(status().isOk());
        mockMvc.perform(get("/api-docs/swagger-config"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.url").value("/api-docs"));
    }

    @Test
    void documentsTheOAuthEndpoints() throws Exception {
        mockMvc.perform(get("/api-docs"))
                .andExpect(jsonPath("$.paths['/oauth/authorize'].get").exists())
                .andExpect(jsonPath("$.paths['/oauth/authorize'].post").exists())
                .andExpect(jsonPath("$.paths['/oauth/token'].post").exists())
                .andExpect(jsonPath("$.paths['/oauth/revoke'].post").exists())
                .andExpect(jsonPath("$.paths['/.well-known/oauth-authorization-server'].get").exists());
    }

    @Test
    void documentsMastodonsTokenEntity() throws Exception {
        var token = "$.components.schemas.Token.properties";
        var requestBody = "$.paths['/oauth/token'].post.requestBody.content";
        mockMvc.perform(get("/api-docs"))
                .andExpect(jsonPath(token + ".created_at.type").value("integer"))
                .andExpect(jsonPath(token + ".access_token").exists())
                .andExpect(jsonPath(token + ".expires_in").doesNotExist())
                .andExpect(jsonPath("$.paths['/oauth/token'].post.responses['200'].content['application/json'].schema"
                        + "['$ref']").value("#/components/schemas/Token"))
                .andExpect(jsonPath(requestBody + "['application/x-www-form-urlencoded']").exists())
                .andExpect(jsonPath(requestBody + "['application/json']").exists())
                .andExpect(jsonPath("$.paths['/oauth/revoke'].post.requestBody.content['application/json']")
                        .exists())
                .andExpect(jsonPath("$.paths['/oauth/revoke'].post.responses['403']").exists());
    }

    @Test
    void listsEverySupportedScope() throws Exception {
        var document = document();
        for (var flow : List.of("authorizationCode", "clientCredentials")) {
            var scopes = document.at("/components/securitySchemes/oauth2/flows/" + flow + "/scopes");
            assertThat(scopes.propertyNames()).containsExactlyElementsOf(OAuthScopes.supported());
        }
    }

    @Test
    void documentsTheScopesEachEndpointNeeds() throws Exception {
        mockMvc.perform(get("/api-docs"))
                .andExpect(jsonPath("$.paths['/api/v1/statuses'].get.security[0].oauth2[0]").value("read:statuses"))
                .andExpect(jsonPath("$.paths['/api/v1/statuses'].get.security[1]").isEmpty())
                .andExpect(jsonPath("$.paths['/api/v1/statuses'].get.responses['422']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/statuses'].post.security[0].oauth2[0]").value("write:statuses"))
                .andExpect(jsonPath("$.paths['/api/v1/statuses'].post.security.length()").value(1))
                .andExpect(jsonPath("$.paths['/api/v1/statuses/{id}'].get.security[0].oauth2[0]")
                        .value("read:statuses"))
                .andExpect(jsonPath("$.paths['/api/v1/statuses/{id}'].get.security[1]").isEmpty())
                .andExpect(jsonPath("$.paths['/api/v1/accounts'].get.security[0].oauth2[0]").value("read:accounts"))
                .andExpect(jsonPath("$.paths['/api/v1/accounts'].get.security[1]").isEmpty())
                .andExpect(jsonPath("$.paths['/api/v1/accounts'].get.responses['422']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/accounts/verify_credentials'].get.security[*].oauth2[0]")
                        .value(containsInAnyOrder("profile", "read:accounts")))
                .andExpect(jsonPath("$.paths['/api/v1/apps/verify_credentials'].get.security[0].oauth2").isEmpty())
                .andExpect(jsonPath("$.paths['/api/v1/admin/domain_blocks'].get.security[0].oauth2[0]")
                        .value("admin:read:domain_blocks"))
                .andExpect(jsonPath("$.paths['/api/v1/admin/domain_allows'].get.security[0].oauth2[0]")
                        .value("admin:read:domain_allows"))
                .andExpect(jsonPath("$.paths['/api/v1/instance'].get.security").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/apps'].post.security").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/streaming/user'].get.security[0].oauth2[0]").value("read:statuses"))
                .andExpect(jsonPath("$.paths['/api/v1/streaming/user/notification'].get.security[0].oauth2[0]")
                        .value("read:notifications"))
                .andExpect(jsonPath("$.paths['/api/v1/streaming/public'].get.security[*].oauth2")
                        .value(hasItem(List.of("read:statuses"))))
                .andExpect(jsonPath("$.paths['/api/v1/streaming'].get.security.length()").value(2))
                .andExpect(jsonPath("$.paths['/api/v1/streaming'].get.responses['401'].content['application/json'].schema['$ref']")
                        .value("#/components/schemas/Error"));
    }

    /**
     * Endpoints that work with no token at all. Any other API endpoint that's added has to say what it needs.
     */
    @Test
    void everyApiEndpointThatNeedsATokenSaysSo() throws Exception {
        var noToken = Set.of("post /api/v1/apps", "get /api/v1/instance", "get /api/v1/instance/peers", "get /api/v1/instance/rules",
                "get /api/v1/instance/activity", "get /api/v1/instance/extended_description",
                "get /api/v1/instance/domain_blocks", "get /api/v1/instance/translation_languages",
                "get /api/v2/instance",
                "get /api/v1/streaming/health", "get /api/v1/custom_emojis",
                "get /api/v1/pleroma/emoji", "get /api/pleroma/emoji",
                "get /api/pleroma/emoji.json",
                "get /api/pleroma/frontend_configurations");
        var undocumented = new ArrayList<String>();
        for (var path : document().get("paths").properties()) {
            if (!path.getKey().startsWith("/api/")) {
                continue;
            }
            for (var operation : path.getValue().properties()) {
                var name = operation.getKey() + " " + path.getKey();
                var security = operation.getValue().path("security");
                if (!noToken.contains(name) && security.isEmpty()) {
                    undocumented.add(name);
                }
            }
        }
        assertThat(undocumented).isEmpty();
    }

    @Test
    void describesEveryEndpoint() throws Exception {
        var undescribed = new ArrayList<String>();
        var operationIds = new ArrayList<String>();
        for (var path : document().get("paths").properties()) {
            for (var operation : path.getValue().properties()) {
                var name = operation.getKey() + " " + path.getKey();
                var op = operation.getValue();
                var docs = op.path("externalDocs").path("url").asString("");
                // Pleroma's extensions, which Mastodon doesn't have, link to Akkoma's documentation of them, including
                // the few that Pleroma put under Mastodon's paths, and GoToSocial's link to GoToSocial's. Akkoma
                // has no bookmark folders, so those link to Pleroma's.
                var linksToMastodon = docs.startsWith("https://docs.joinmastodon.org/methods/")
                        || ((path.getKey().startsWith("/api/v1/pleroma/") || path.getKey().startsWith("/api/pleroma/")
                        || PLEROMA_PATHS.contains(path.getKey()))
                        && docs.startsWith("https://docs.akkoma.dev/"))
                        || (path.getKey().startsWith("/api/v1/pleroma/bookmark_folders")
                        && docs.startsWith("https://docs.pleroma.social/"))
                        || (path.getKey().startsWith("/api/v1/interaction_requests")
                        && docs.startsWith("https://docs.gotosocial.org/"));
                if (op.path("summary").asString("").isEmpty()
                        || (path.getKey().startsWith("/api/") && !linksToMastodon)) {
                    undescribed.add(name);
                }
                operationIds.add(op.path("operationId").asString(""));
            }
        }
        assertThat(undescribed).isEmpty();
        // springdoc adds a number to repeated IDs.
        assertThat(operationIds).doesNotHaveDuplicates().noneMatch(id -> id.isEmpty() || id.matches(".*_\\d+"));
    }

    @Test
    void describesTheServer() throws Exception {
        mockMvc.perform(get("/api-docs"))
                .andExpect(jsonPath("$.info.title").value("Elysium"))
                .andExpect(jsonPath("$.info.description").value(containsString("Mastodon")))
                .andExpect(jsonPath("$.tags[0].name").value("Apps"))
                .andExpect(jsonPath("$.tags[1].name").value("OAuth"));
    }

    @Test
    void namesSchemasAfterMastodonsEntities() throws Exception {
        var schemas = document().get("components").get("schemas");
        assertThat(schemas.propertyNames()).contains(
                "Account", "CredentialAccount", "Status", "Relationship", "Application", "Instance", "Search", "Tag",
                "AdminAccount", "AdminDomainBlock", "AdminDomainAllow", "AdminIpBlock", "AdminEmailDomainBlock",
                "AdminCanonicalEmailBlock", "DomainBlock", "Error", "Poll", "Filter", "FilterKeyword", "FilterStatus",
                "FilterResult", "V1_Filter", "V1_NotificationPolicy");
    }

    @Test
    void documentsApiErrorBodies() throws Exception {
        var wrong = new ArrayList<String>();
        for (var path : document().get("paths").properties()) {
            if (!path.getKey().startsWith("/api/")) {
                continue;
            }
            for (var operation : path.getValue().properties()) {
                for (var response : operation.getValue().path("responses").properties()) {
                    if (path.getKey().equals("/api/v1/instance/domain_blocks") && operation.getKey().equals("get")
                            && response.getKey().equals("404")) {
                        assertThat(response.getValue().has("content")).isFalse();
                        continue;
                    }
                    var schema = response.getValue().at("/content/application~1json/schema/$ref").asString("");
                    if (response.getKey().startsWith("4") && !schema.equals("#/components/schemas/Error")) {
                        wrong.add(operation.getKey() + " " + path.getKey() + " " + response.getKey());
                    }
                }
            }
        }
        assertThat(wrong).isEmpty();
        mockMvc.perform(get("/api-docs"))
                .andExpect(jsonPath("$.paths['/api/v1/statuses'].post.responses['401']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/statuses'].post.responses['403']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/apps/verify_credentials'].get.responses['403']").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/instance/domain_blocks'].get.responses['404']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/instance'].get.responses['401']").doesNotExist());
    }

    @Test
    void documentsTheFederationEndpoints() throws Exception {
        var actor = "$.paths['/users/{username}'].get";
        mockMvc.perform(get("/api-docs"))
                .andExpect(jsonPath("$.paths['/.well-known/webfinger'].get.tags[0]").value("WebFinger"))
                .andExpect(jsonPath("$.paths['/.well-known/nodeinfo'].get").exists())
                .andExpect(jsonPath("$.paths['/nodeinfo/2.0'].get").exists())
                .andExpect(jsonPath("$.paths['/nodeinfo/2.1'].get").exists())
                .andExpect(jsonPath("$.paths['/actor'].get").exists())
                .andExpect(jsonPath("$.paths['/users/{username}/statuses/{id}'].get").exists())
                .andExpect(jsonPath("$.paths['/users/{username}/followers'].get").exists())
                .andExpect(jsonPath("$.paths['/users/{username}/following'].get").exists())
                .andExpect(jsonPath("$.paths['/users/{username}/outbox'].get").exists())
                .andExpect(jsonPath("$.paths['/actor/outbox'].get").exists())
                .andExpect(jsonPath(actor + ".tags[0]").value("ActivityPub"))
                .andExpect(jsonPath(actor + ".responses['200'].content['application/activity+json'].schema['$ref']")
                        .value("#/components/schemas/Person"))
                .andExpect(jsonPath(actor + ".responses['200'].content['text/html']").exists())
                .andExpect(jsonPath(actor + ".responses['404'].content").doesNotExist())
                .andExpect(jsonPath(actor + ".responses['410'].content['application/activity+json'].schema['$ref']")
                        .value("#/components/schemas/Tombstone"));
    }

    @Test
    void documentsWhatEveryInboxTakes() throws Exception {
        for (var path : List.of("/users/{username}/inbox", "/inbox", "/actor/inbox")) {
            var inbox = "$.paths['" + path + "'].post";
            mockMvc.perform(get("/api-docs"))
                    .andExpect(jsonPath(inbox + ".requestBody.content['application/activity+json']").exists())
                    .andExpect(jsonPath(inbox + ".parameters[?(@.name == 'Signature')].in").value("header"))
                    .andExpect(jsonPath(inbox + ".responses['202']").exists())
                    .andExpect(jsonPath(inbox + ".responses['200']").doesNotExist())
                    .andExpect(jsonPath(inbox + ".responses['429'].headers['Retry-After']").exists());
        }
        mockMvc.perform(get("/api-docs"))
                .andExpect(jsonPath("$.paths['/users/{username}/inbox'].post.responses['410']").exists())
                .andExpect(jsonPath("$.paths['/inbox'].post.responses['410']").doesNotExist());
    }

    @Test
    void leavesOutHtmlPages() throws Exception {
        mockMvc.perform(get("/api-docs"))
                .andExpect(jsonPath("$.paths['/login']").doesNotExist())
                .andExpect(jsonPath("$.paths['/signup']").doesNotExist())
                .andExpect(jsonPath("$.paths['/oauth/consent']").doesNotExist());
    }

    @Test
    void swaggerUiSignsInWithPkce() throws Exception {
        mockMvc.perform(get("/api-docs/swagger-ui/swagger-initializer.js"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("\"usePkceWithAuthorizationCodeGrant\":true")));
    }

    @Test
    void theDefaultPathsAreClosed() throws Exception {
        mockMvc.perform(get("/v3/api-docs")).andExpect(status().isNotFound());
        mockMvc.perform(get("/swagger-ui.html")).andExpect(status().isNotFound());
        mockMvc.perform(get("/swagger-ui/index.html")).andExpect(status().isNotFound());
    }

    @Test
    void documentsInboxPathsSchemasAndScopes() throws Exception {
        var document = document();
        var expected = Map.ofEntries(
                Map.entry("/api/v1/notifications", "get"),
                Map.entry("/api/v1/notifications/{id}", "get"),
                Map.entry("/api/v1/notifications/clear", "post"),
                Map.entry("/api/v1/notifications/{id}/dismiss", "post"),
                Map.entry("/api/v1/notifications/unread_count", "get"),
                Map.entry("/api/v1/notifications/destroy_multiple", "delete"),
                Map.entry("/api/v2/notifications", "get"),
                Map.entry("/api/v2/notifications/{group_key}", "get"),
                Map.entry("/api/v2/notifications/{group_key}/accounts", "get"),
                Map.entry("/api/v2/notifications/{group_key}/dismiss", "post"),
                Map.entry("/api/v2/notifications/unread_count", "get"),
                Map.entry("/api/v1/conversations", "get"),
                Map.entry("/api/v1/conversations/{id}", "delete"),
                Map.entry("/api/v1/conversations/{id}/read", "post"),
                Map.entry("/api/v1/markers", "post"));
        for (var entry : expected.entrySet()) {
            var operation = document.get("paths").get(entry.getKey()).get(entry.getValue());
            assertThat(operation).as(entry.toString()).isNotNull();
            var notification = entry.getKey().contains("notifications");
            var read = entry.getValue().equals("get");
            var scope = notification ? (read ? "read:notifications" : "write:notifications")
                    : entry.getKey().contains("markers") ? "write:statuses" : read ? "read:statuses" : "write:conversations";
            assertThat(operation.at("/security/0/oauth2/0").asString()).isEqualTo(scope);
            assertThat(operation.path("responses").propertyNames()).contains("200", "401", "403", "422");
        }
        assertThat(document.get("components").get("schemas").propertyNames()).contains(
                "Notification", "NotificationGroup", "GroupedNotificationsResults", "Conversation", "Marker", "UnreadCount", "PartialAccountWithAvatar");
        assertThat(document.get("paths").get("/api/v1/markers").get("get").at("/security/0/oauth2/0").asString()).isEqualTo("read:statuses");
    }

    @Test
    void documentsInboxPagingAndMarkerRequestFormats() throws Exception {
        var document = document();
        for (var path : List.of("/api/v1/notifications", "/api/v2/notifications", "/api/v1/conversations")) {
            var operation = document.get("paths").get(path).get("get");
            assertThat(operation.at("/responses/200/headers/Link").isMissingNode()).isFalse();
            for (var parameter : operation.path("parameters")) {
                assertThat(parameter.path("in").asString()).as(path + " " + parameter).isEqualTo("query");
            }
        }
        var marker = document.get("paths").get("/api/v1/markers").get("post");
        assertThat(marker.at("/requestBody/content").propertyNames()).contains(
                "application/json", "application/x-www-form-urlencoded", "multipart/form-data");
        assertThat(marker.path("responses").propertyNames()).contains("409", "413");
    }

    @Test
    void documentsFollowRequests() throws Exception {
        var paths = document().get("paths");
        var list = paths.get("/api/v1/follow_requests").get("get");
        assertThat(list.at("/security/0/oauth2/0").asString()).isEqualTo("read:follows");
        assertThat(list.at("/responses/200/headers/Link").isMissingNode()).isFalse();
        for (var answer : List.of("authorize", "reject")) {
            var operation = paths.get("/api/v1/follow_requests/{account_id}/" + answer).get("post");
            assertThat(operation.at("/security/0/oauth2/0").asString()).isEqualTo("write:follows");
            assertThat(operation.path("responses").propertyNames()).contains("200", "401", "403", "404", "422");
        }
    }

    @Test
    void documentsBlocksAndMutes() throws Exception {
        var paths = document().get("paths");
        for (var list : List.of(Map.entry("/api/v1/blocks", "read:blocks"), Map.entry("/api/v1/mutes", "read:mutes"),
                Map.entry("/api/v1/domain_blocks", "read:blocks"))) {
            var operation = paths.get(list.getKey()).get("get");
            assertThat(operation.at("/security/0/oauth2/0").asString()).isEqualTo(list.getValue());
            assertThat(operation.at("/responses/200/headers/Link").isMissingNode()).isFalse();
        }
        for (var action : List.of(Map.entry("block", "write:blocks"), Map.entry("unblock", "write:blocks"),
                Map.entry("mute", "write:mutes"), Map.entry("unmute", "write:mutes"))) {
            var operation = paths.get("/api/v1/accounts/{id}/" + action.getKey()).get("post");
            assertThat(operation.at("/security/0/oauth2/0").asString()).isEqualTo(action.getValue());
            assertThat(operation.path("responses").propertyNames()).contains("200", "401", "403", "404", "422");
        }
        assertThat(paths.at("/~1api~1v1~1accounts~1{id}~1follow/post/responses").propertyNames()).contains("403");
        for (var method : List.of("post", "delete")) {
            var operation = paths.get("/api/v1/domain_blocks").get(method);
            assertThat(operation.at("/security/0/oauth2/0").asString()).isEqualTo("write:blocks");
            assertThat(operation.path("responses").propertyNames()).contains("200", "413", "422");
        }
    }

    private JsonNode document() throws Exception {
        return json.readTree(mockMvc.perform(get("/api-docs")).andReturn().getResponse().getContentAsString());
    }
}
