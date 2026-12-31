package dev.biribiri.elysium;

import dev.biribiri.elysium.actor.Actor;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.auth.Permission;
import dev.biribiri.elysium.auth.TokenPrincipal;
import dev.biribiri.elysium.content.Trends;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.Instant;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.opaqueToken;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Trends when the operator requires admins to approve what trends.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = "elysium.trends.review-required=true")
@AutoConfigureMockMvc
class TrendsReviewRequiredIntegrationTests {

    private static Instant started;

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcClient jdbc;
    @Autowired
    private ActorService actors;

    private Actor alice;
    private Actor bob;

    @BeforeAll
    static void rememberTheStart() {
        started = Instant.now();
    }

    @BeforeEach
    void setUp() {
        TestEvents.awaitHandled(jdbc, started);
        jdbc.sql("DELETE FROM status").update();
        jdbc.sql("DELETE FROM tag_trend_review").update();
        jdbc.sql("DELETE FROM link_trend_review").update();
        alice = local("reviewalice");
        bob = local("reviewbob");
    }

    @Test
    void onlyApprovedTagsTrend() throws Exception {
        for (var actor : new Actor[]{alice, bob}) {
            mvc.perform(post("/api/v1/statuses").with(token(actor, "write:statuses"))
                            .contentType(MediaType.APPLICATION_FORM_URLENCODED).param("status", "#Cats #Birds"))
                    .andExpect(status().isOk());
        }

        mvc.perform(get("/api/v1/trends/tags")).andExpect(jsonPath("$", empty()));
        mvc.perform(get("/api/v1/admin/trends/tags").with(token(alice, "admin:read")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id", contains("birds", "cats")))
                .andExpect(jsonPath("$[0].trendable").value(false))
                .andExpect(jsonPath("$[0].requires_review").value(true));

        mvc.perform(post("/api/v1/admin/trends/tags/cats/approve").with(token(alice, "admin:write")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.trendable").value(true))
                .andExpect(jsonPath("$.requires_review").value(false));
        mvc.perform(post("/api/v1/admin/trends/tags/birds/reject").with(token(alice, "admin:write")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.trendable").value(false))
                .andExpect(jsonPath("$.requires_review").value(false));
        mvc.perform(get("/api/v1/trends/tags")).andExpect(jsonPath("$[*].name", contains("cats")));
    }

    @Test
    void onlyApprovedLinksHaveTimelines() throws Exception {
        var url = "https://news.example/review";
        for (var actor : new Actor[]{alice, bob}) {
            mvc.perform(post("/api/v1/statuses").with(token(actor, "write:statuses"))
                            .contentType(MediaType.APPLICATION_FORM_URLENCODED).param("status", "Read " + url))
                    .andExpect(status().isOk());
        }

        mvc.perform(get("/api/v1/timelines/link").param("url", url)).andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/admin/trends/links/" + Trends.linkId(url) + "/approve")
                .with(token(alice, "admin:write"))).andExpect(status().isOk());
        // Neither account is discoverable, so the link has a timeline with nothing in it.
        mvc.perform(get("/api/v1/timelines/link").param("url", url)).andExpect(status().isOk())
                .andExpect(jsonPath("$", empty()));
    }

    /**
     * An admin scope comes with an admin's permissions, since only an admin would have one.
     */
    private static RequestPostProcessor token(Actor actor, String scope) {
        var now = Instant.now();
        var permissions = scope.startsWith("admin") ? EnumSet.allOf(Permission.class) : Set.<Permission>of();
        return opaqueToken().principal(new TokenPrincipal("review-test", Optional.of(actor.id()),
                Set.of(scope), now, now.plusSeconds(3600), "review-test", permissions));
    }

    private Actor local(String name) {
        return actors.findLocalByUsername(name).orElseGet(() -> actors.createLocalIfAbsent(name, actor -> {}).orElseThrow());
    }
}
