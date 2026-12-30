package dev.biribiri.elysium;

import dev.biribiri.elysium.actor.Actor;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.actor.Ids;
import dev.biribiri.elysium.auth.Permission;
import dev.biribiri.elysium.auth.TokenPrincipal;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.opaqueToken;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The admin API's dimensions, measures, and retention. Most of what's counted is stored directly, since the days it's from
 * are what matters.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = {
        "elysium.instance.base-url=https://metrics.elysium.example",
        "elysium.jobs.worker-enabled=false"
})
@AutoConfigureMockMvc
class AdminMetricsIntegrationTests {

    private static final String DIMENSIONS = "dimensions";
    private static final String MEASURES = "measures";
    private static final String RETENTION = "retention";
    /** Two days, with the days around them left for what shouldn't count. */
    private static final String RANGE = "\"start_at\": \"2025-03-10\", \"end_at\": \"2025-03-11\"";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcClient jdbc;
    @Autowired
    private ActorService actors;
    @Autowired
    private org.springframework.context.ApplicationContext context;

    private Actor alice;
    private Actor bob;

    @BeforeEach
    void setUp() throws Exception {
        clearCache();
        jdbc.sql("DELETE FROM report").update();
        jdbc.sql("DELETE FROM media_attachment").update();
        jdbc.sql("DELETE FROM status").update();
        jdbc.sql("DELETE FROM follow").update();
        jdbc.sql("DELETE FROM posting_default").update();
        jdbc.sql("DELETE FROM account_use_day").update();
        jdbc.sql("DELETE FROM actor WHERE NOT is_local").update();
        jdbc.sql("UPDATE local_account SET created_at = '2024-01-01T00:00:00Z'").update();
        alice = local("metricsalice");
        bob = local("metricsbob");
        jdbc.sql("UPDATE local_account SET created_at = '2024-01-01T00:00:00Z'").update();
    }

    // Access

    @Test
    void rolesThatSeeTheDashboardCanReadThem() throws Exception {
        for (var permissions : List.of(EnumSet.allOf(Permission.class), Set.of(Permission.VIEW_DASHBOARD))) {
            for (var path : new String[]{DIMENSIONS, MEASURES, RETENTION}) {
                request(path, "{\"keys\": [\"new_users\"], " + RANGE + "}", "admin:read", permissions)
                        .andExpect(status().isOk());
            }
        }
    }

    @Test
    void otherPeopleAndNarrowerTokensCanNot() throws Exception {
        for (var path : new String[]{DIMENSIONS, MEASURES, RETENTION}) {
            request(path, "{}", "admin:read", Set.of()).andExpect(status().isForbidden());
            request(path, "{}", "admin:read:accounts", EnumSet.allOf(Permission.class)).andExpect(status().isForbidden());
            mvc.perform(post("/api/v1/admin/" + path).contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isUnauthorized());
        }
    }

    // Measures

    @Test
    void countsNewUsersByUtcDayAndComparesThemWithTheDaysBefore() throws Exception {
        createdAt(alice, "2025-03-10T00:00:00Z");
        createdAt(bob, "2025-03-11T23:59:59.999Z");
        createdAt(local("metricscarol"), "2025-03-12T00:00:00Z");
        createdAt(local("metricsdave"), "2025-03-09T23:59:59.999Z");
        createdAt(local("metricserin"), "2025-03-07T23:59:59.999Z");

        measure("new_users", "")
                .andExpect(jsonPath("$[0].key").value("new_users"))
                .andExpect(jsonPath("$[0].unit").isEmpty())
                .andExpect(jsonPath("$[0].unit").hasJsonPath())
                .andExpect(jsonPath("$[0].total").value("2"))
                .andExpect(jsonPath("$[0].previous_total").value("1"))
                .andExpect(jsonPath("$[0].human_value").doesNotHaveJsonPath())
                .andExpect(jsonPath("$[0].data[*].date", contains("2025-03-10T00:00:00Z", "2025-03-11T00:00:00Z")))
                .andExpect(jsonPath("$[0].data[*].value", contains("1", "1")));
    }

    @Test
    void countsAnActiveUserOnceInTheTotalAndOnEachDay() throws Exception {
        var today = LocalDate.now(ZoneOffset.UTC);
        used(alice, today.minusDays(2));
        used(alice, today.minusDays(3));
        used(bob, today.minusDays(3));
        used(bob, today.minusDays(4));

        measures("{\"keys\": [\"active_users\"], \"start_at\": \"%s\", \"end_at\": \"%s\"}"
                .formatted(today.minusDays(3), today.minusDays(2)))
                .andExpect(jsonPath("$[0].total").value("2"))
                .andExpect(jsonPath("$[0].previous_total").value("1"))
                .andExpect(jsonPath("$[0].data[*].value", contains("2", "1")));
    }

    @Test
    void leavesOutTheLastDayKeptForAnAccountThatWasNotUsedSince() throws Exception {
        var longAgo = LocalDate.now(ZoneOffset.UTC).minusDays(300);
        used(alice, longAgo);
        language(alice, "de");

        measures("{\"keys\": [\"active_users\"], \"start_at\": \"%1$s\", \"end_at\": \"%1$s\"}".formatted(longAgo))
                .andExpect(jsonPath("$[0].total").value("0"));
        dimensions("{\"keys\": [\"languages\"], \"start_at\": \"%1$s\", \"end_at\": \"%1$s\"}".formatted(longAgo))
                .andExpect(jsonPath("$[0].data", empty()));
    }

    @Test
    void countsLocalInteractions() throws Exception {
        var remote = remote("rita", "social.example", null);
        var target = stored(remote, "2025-03-01T00:00:00Z", null);
        var own = stored(alice, "2025-03-10T01:00:00Z", null);
        like(alice, target, "2025-03-10T02:00:00Z");
        like(remote, own, "2025-03-10T02:00:00Z");
        boost(alice, target, "2025-03-11T02:00:00Z");
        reply(alice, target, remote, "2025-03-11T03:00:00Z");
        reply(alice, own, alice, "2025-03-11T04:00:00Z");
        like(bob, target, "2025-03-09T00:00:00Z");

        measure("interactions", "")
                .andExpect(jsonPath("$[0].total").value("3"))
                .andExpect(jsonPath("$[0].previous_total").value("1"))
                .andExpect(jsonPath("$[0].data[*].value", contains("1", "2")));
    }

    @Test
    void countsReports() throws Exception {
        var remote = remote("rita", "social.example", null);
        report(alice, remote, "2025-03-10T10:00:00Z", "2025-03-11T10:00:00Z");
        report(alice, remote, "2025-03-10T11:00:00Z", null);
        report(remote, alice, "2025-03-08T11:00:00Z", "2025-03-12T00:00:00Z");

        measures("""
                {"keys": ["opened_reports", "resolved_reports", "instance_reports"], %s,
                 "instance_reports": {"domain": "social.example"}}""".formatted(RANGE))
                .andExpect(jsonPath("$[*].key", contains("opened_reports", "resolved_reports", "instance_reports")))
                .andExpect(jsonPath("$[0].total").value("2"))
                .andExpect(jsonPath("$[0].previous_total").value("1"))
                .andExpect(jsonPath("$[0].data[*].value", contains("2", "0")))
                .andExpect(jsonPath("$[1].total").value("1"))
                .andExpect(jsonPath("$[1].data[*].value", contains("0", "1")))
                .andExpect(jsonPath("$[2].total").value("2"));
    }

    @Test
    void countsATagsUses() throws Exception {
        var remote = remote("rita", "social.example", null);
        tagged(alice, "2025-03-10T00:00:00Z", "en", "public");
        tagged(alice, "2025-03-11T00:00:00Z", "en", "public");
        tagged(remote, "2025-03-11T23:59:59Z", null, "public");
        tagged(bob, "2025-03-09T00:00:00Z", "de", "public");
        // A tag's history doesn't count this either.
        tagged(bob, "2025-03-10T00:00:00Z", "de", "unlisted");

        measures("""
                {"keys": ["tag_uses", "tag_accounts", "tag_servers"], %s, "tag_uses": {"id": "#Cats"},
                 "tag_accounts": {"id": "cats"}, "tag_servers": {"id": "cats"}}""".formatted(RANGE))
                .andExpect(jsonPath("$[0].total").value("3"))
                .andExpect(jsonPath("$[0].previous_total").value("1"))
                .andExpect(jsonPath("$[0].data[*].value", contains("1", "2")))
                .andExpect(jsonPath("$[1].total").value("2"))
                .andExpect(jsonPath("$[1].data[*].value", contains("1", "2")))
                .andExpect(jsonPath("$[2].total").value("2"))
                .andExpect(jsonPath("$[2].data[*].value", contains("1", "2")));
        dimensions("""
                {"keys": ["tag_servers", "tag_languages"], %s, "tag_servers": {"id": "cats"},
                 "tag_languages": {"id": "cats"}}""".formatted(RANGE))
                .andExpect(jsonPath("$[0].data[*].key", contains("metrics.elysium.example", "social.example")))
                .andExpect(jsonPath("$[0].data[*].value", contains("2", "1")))
                .andExpect(jsonPath("$[1].data[*].key", contains("en", "und")))
                .andExpect(jsonPath("$[1].data[*].human_key", contains("English", "None")));
    }

    @Test
    void countsAStatusStoredLongAfterItWasPublished() throws Exception {
        var remote = remote("rita", "social.example", null);
        // As when a boost of an old post is what brings it here.
        var id = Ids.timeOrdered(Instant.parse("2025-04-10T00:00:00Z"));
        jdbc.sql("""
                        INSERT INTO status (id, uri, actor_id, text, content, visibility, published_at)
                        VALUES (:id, :uri, :author, 'Hi', 'Hi', 'public', '2025-03-10T00:00:00Z')
                        """)
                .param("id", id).param("uri", "https://statuses.example/" + id).param("author", remote.id()).update();
        jdbc.sql("INSERT INTO status_tag (status_id, name) VALUES (:id, 'cats')").param("id", id).update();

        measure("tag_uses", "\"tag_uses\": {\"id\": \"cats\"}")
                .andExpect(jsonPath("$[0].total").value("1"))
                .andExpect(jsonPath("$[0].data[*].value", contains("1", "0")));
        dimensions("{\"keys\": [\"servers\"], " + RANGE + "}")
                .andExpect(jsonPath("$[0].data[*].key", contains("social.example")));
    }

    @Test
    void findsAServerWithAPortWhetherOrNotSubdomainsCount() throws Exception {
        remote("rita", "social.example:8443", null);
        var keys = new String[]{"instance_accounts"};
        var server = "\"domain\": \"social.example:8443\"";

        measures(forServer(keys, server)).andExpect(jsonPath("$[0].total").value("1"));
        measures(forServer(keys, server + ", \"include_subdomains\": true")).andExpect(jsonPath("$[0].total").value("1"));
    }

    @Test
    void countsWhatIsKnownFromAServer() throws Exception {
        var rita = remote("rita", "social.example", null);
        var sam = remote("sam", "web.social.example", null);
        // Its address is on the domain, though its actor isn't.
        var tom = remote("tom", "elsewhere.example", "tom@social.example");
        remote("una", "antisocial.example", null);
        jdbc.sql("UPDATE actor SET created_at = '2025-03-10T12:00:00Z' WHERE id = :id").param("id", rita.id()).update();
        follow(alice, rita, "2025-03-10T00:00:00Z", "accepted");
        follow(bob, rita, "2025-01-01T00:00:00Z", "accepted");
        follow(alice, tom, "2025-03-11T00:00:00Z", "pending");
        follow(tom, alice, "2025-03-11T00:00:00Z", "accepted");
        follow(sam, alice, "2025-03-11T00:00:00Z", "accepted");
        var status = stored(rita, "2025-03-10T00:00:00Z", "fr");
        stored(rita, "2024-03-10T00:00:00Z", "fr");
        attachment(rita, status, "2025-03-11T00:00:00Z", 1536, true);
        attachment(rita, status, "2025-03-11T00:00:00Z", 4096, false);

        var keys = new String[]{"instance_accounts", "instance_follows", "instance_followers", "instance_statuses",
                "instance_media_attachments"};
        var exact = "\"domain\": \"Social.example\"";
        measures(forServer(keys, exact))
                .andExpect(jsonPath("$[*].total", contains("2", "2", "1", "2", "1536")))
                .andExpect(jsonPath("$[0].previous_total").doesNotHaveJsonPath())
                .andExpect(jsonPath("$[0].data[0].value").value("1"))
                .andExpect(jsonPath("$[1].data[*].value", contains("1", "0")))
                .andExpect(jsonPath("$[2].data[*].value", contains("0", "1")))
                .andExpect(jsonPath("$[3].data[*].value", contains("1", "0")))
                .andExpect(jsonPath("$[4].unit").value("bytes"))
                .andExpect(jsonPath("$[4].human_value").value("1.5 KB"))
                .andExpect(jsonPath("$[4].data[*].value", contains("0", "1536")));
        measures(forServer(keys, exact + ", \"include_subdomains\": true"))
                .andExpect(jsonPath("$[*].total", contains("3", "2", "2", "2", "1536")));
        measures(forServer(keys, "\"domain\": \"metrics.elysium.example\""))
                .andExpect(jsonPath("$[*].total", contains("0", "0", "0", "0", "0")));

        dimensions(forServer(new String[]{"instance_accounts", "instance_languages"}, exact))
                .andExpect(jsonPath("$[0].data[*].key", contains("rita", "tom")))
                .andExpect(jsonPath("$[0].data[*].value", contains("2", "0")))
                .andExpect(jsonPath("$[1].data[*].human_key", contains("French")))
                .andExpect(jsonPath("$[1].data[*].value", contains("1")));
    }

    // Dimensions

    @Test
    void countsStatusesByServer() throws Exception {
        var tom = remote("tom", "elsewhere.example", "tom@social.example");
        stored(alice, "2025-03-10T00:00:00Z", null);
        stored(tom, "2025-03-10T00:00:00Z", null);
        stored(tom, "2025-03-11T23:59:59Z", null);
        stored(tom, "2025-03-12T00:00:00Z", null);
        stored(tom, "2025-03-09T23:59:59Z", null);

        dimensions("{\"keys\": [\"servers\"], " + RANGE + "}")
                .andExpect(jsonPath("$[0].data[*].key", contains("social.example", "metrics.elysium.example")))
                .andExpect(jsonPath("$[0].data[*].value", contains("2", "1")))
                .andExpect(jsonPath("$[0].data[0].human_key").value("social.example"))
                .andExpect(jsonPath("$[0].data[0].unit").doesNotHaveJsonPath());
        dimensions("{\"keys\": [\"servers\"], \"limit\": 1, " + RANGE + "}")
                .andExpect(jsonPath("$[0].data", hasSize(1)));
    }

    @Test
    void countsActiveAccountsByTheirDefaultLanguage() throws Exception {
        var today = LocalDate.now(ZoneOffset.UTC);
        used(alice, today);
        used(bob, today);
        language(alice, "de");

        dimensions("{\"keys\": [\"languages\"], \"start_at\": \"%1$s\", \"end_at\": \"%1$s\"}".formatted(today))
                .andExpect(jsonPath("$[0].data", hasSize(1)))
                .andExpect(jsonPath("$[0].data[0].key").value("de"))
                .andExpect(jsonPath("$[0].data[0].human_key").value("German"))
                .andExpect(jsonPath("$[0].data[0].value").value("1"));
    }

    @Test
    void describesTheServerWithoutDates() throws Exception {
        dimensions("{\"keys\": [\"software_versions\", \"space_usage\"]}")
                .andExpect(jsonPath("$[0].data[*].key", contains("elysium", "java", "postgresql")))
                .andExpect(jsonPath("$[0].data[2].value", matchesPattern("\\d+[\\w.]*")))
                .andExpect(jsonPath("$[1].data[*].key", contains("postgresql", "media")))
                .andExpect(jsonPath("$[1].data[0].value", matchesPattern("\\d+")))
                .andExpect(jsonPath("$[1].data[0].unit").value("bytes"))
                .andExpect(jsonPath("$[1].data[0].human_value", endsWith("MB")));
    }

    @Test
    void readsNestedParametersFromAForm() throws Exception {
        tagged(alice, "2025-03-10T00:00:00Z", "en", "public");

        mvc.perform(post("/api/v1/admin/measures").with(token("admin:read", EnumSet.allOf(Permission.class)))
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("keys[]", "tag_uses", "new_users")
                        .param("start_at", "2025-03-10T00:00:00.000Z").param("end_at", "2025-03-11T23:00:00-05:00")
                        .param("tag_uses[id]", "cats"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].key", contains("tag_uses", "new_users")))
                .andExpect(jsonPath("$[0].data", hasSize(2)))
                .andExpect(jsonPath("$[0].total").value("1"));
        mvc.perform(post("/api/v1/admin/dimensions").with(token("admin:read", EnumSet.allOf(Permission.class)))
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("keys[]", "servers").param("limit", "5")
                        .param("start_at", "2025-03-10").param("end_at", "2025-03-11"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].data[*].value", contains("1")));
    }

    // Validation

    @Test
    void skipsKeysItDoesNotKnow() throws Exception {
        measures("{\"keys\": [\"nonsense\"], " + RANGE + "}").andExpect(jsonPath("$", empty()));
        dimensions("{\"keys\": [\"nonsense\"]}").andExpect(jsonPath("$", empty()));
        dimensions("{}").andExpect(jsonPath("$", empty()));
        request(MEASURES, "{" + RANGE + "}").andExpect(status().isUnprocessableContent());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "\"start_at\": \"2025-03-10\"",
            "\"end_at\": \"2025-03-10\"",
            "\"start_at\": \"yesterday\", \"end_at\": \"2025-03-10\"",
            "\"start_at\": \"2025-02-30\", \"end_at\": \"2025-03-10\"",
            "\"start_at\": 20250301, \"end_at\": \"2025-03-10\"",
            "\"start_at\": \"2025-03-11\", \"end_at\": \"2025-03-10\"",
            "\"start_at\": \"1969-12-31\", \"end_at\": \"1970-01-01\"",
            "\"start_at\": \"2025-03-11\", \"end_at\": \"+12025-03-10T00:00:00Z\""
    })
    void refusesDatesItCanNotUse(String dates) throws Exception {
        request(MEASURES, "{\"keys\": [\"new_users\"], " + dates + "}").andExpect(status().isUnprocessableContent());
        request(DIMENSIONS, "{\"keys\": [\"servers\"], " + dates + "}").andExpect(status().isUnprocessableContent());
        request(RETENTION, "{" + dates + "}").andExpect(status().isUnprocessableContent());
    }

    @Test
    void countsNothingAtTheStartOfTheEpoch() throws Exception {
        stored(alice, "2025-03-10T00:00:00Z", null);

        measures("{\"keys\": [\"interactions\"], \"start_at\": \"1970-01-01\", \"end_at\": \"1970-01-01\"}")
                .andExpect(jsonPath("$[0].total").value("0"))
                .andExpect(jsonPath("$[0].previous_total").value("0"));
    }

    @Test
    void cutsLongRanges() throws Exception {
        measures("{\"keys\": [\"new_users\"], \"start_at\": \"2000-01-01\", \"end_at\": \"2025-03-10\"}")
                .andExpect(jsonPath("$[0].data[0].date").value("2023-03-10T00:00:00Z"));
        retention("{\"start_at\": \"2000-01-01\", \"end_at\": \"2025-03-31\"}")
                .andExpect(jsonPath("$", hasSize(32)))
                .andExpect(jsonPath("$[0].period").value("2025-02-28T00:00:00Z"));
        retention("{\"start_at\": \"2000-01-01\", \"end_at\": \"2025-03-31\", \"frequency\": \"month\"}")
                .andExpect(jsonPath("$", hasSize(13)))
                .andExpect(jsonPath("$[0].period").value("2024-03-01T00:00:00Z"));
    }

    @Test
    void needsATagOrDomainForTheKeysAboutOne() throws Exception {
        for (var key : new String[]{"tag_uses", "tag_accounts", "tag_servers", "instance_accounts", "instance_statuses"}) {
            request(MEASURES, "{\"keys\": [\"" + key + "\"], " + RANGE + "}").andExpect(status().isUnprocessableContent());
        }
        for (var key : new String[]{"tag_servers", "tag_languages", "instance_accounts", "instance_languages"}) {
            request(DIMENSIONS, "{\"keys\": [\"" + key + "\"], " + RANGE + "}").andExpect(status().isUnprocessableContent());
        }
        request(MEASURES, "{\"keys\": [\"tag_uses\"], \"tag_uses\": \"cats\", " + RANGE + "}")
                .andExpect(status().isUnprocessableContent());
        request(MEASURES, "{\"keys\": [\"tag_uses\"], \"tag_uses\": {\"id\": \"not a tag\"}, " + RANGE + "}")
                .andExpect(status().isNotFound());
        measure("tag_uses", "\"tag_uses\": {\"id\": \"unused\"}").andExpect(jsonPath("$[0].total").value("0"));
    }

    // Retention

    @Test
    void groupsAccountsByTheDayTheyWereCreated() throws Exception {
        createdAt(alice, "2025-03-10T00:00:00Z");
        used(alice, LocalDate.parse("2025-03-10"));
        used(alice, LocalDate.parse("2025-03-12"));
        // Never used.
        createdAt(bob, "2025-03-10T23:59:59Z");

        retention("{\"start_at\": \"2025-03-10\", \"end_at\": \"2025-03-13\", \"frequency\": \"week\"}")
                .andExpect(jsonPath("$[*].period", contains("2025-03-10T00:00:00Z", "2025-03-11T00:00:00Z",
                        "2025-03-12T00:00:00Z", "2025-03-13T00:00:00Z")))
                .andExpect(jsonPath("$[0].frequency").value("day"))
                .andExpect(jsonPath("$[0].data[*].date", contains("2025-03-10T00:00:00Z", "2025-03-11T00:00:00Z",
                        "2025-03-12T00:00:00Z", "2025-03-13T00:00:00Z")))
                .andExpect(jsonPath("$[0].data[*].value", contains("1", "1", "1", "0")))
                .andExpect(jsonPath("$[0].data[*].rate", contains(0.5, 0.5, 0.5, 0.0)))
                .andExpect(jsonPath("$[1].data", hasSize(3)))
                .andExpect(jsonPath("$[1].data[0].value").value("0"))
                .andExpect(jsonPath("$[1].data[0].rate").value(0.0));
    }

    @Test
    void groupsAccountsByWholeMonths() throws Exception {
        createdAt(alice, "2025-01-02T00:00:00Z");
        used(alice, LocalDate.parse("2025-02-01"));
        createdAt(bob, "2025-03-31T23:59:59Z");
        used(bob, LocalDate.parse("2025-03-31"));

        retention("{\"start_at\": \"2025-01-15\", \"end_at\": \"2025-03-15\", \"frequency\": \"month\"}")
                .andExpect(jsonPath("$[*].period", contains("2025-01-01T00:00:00Z", "2025-02-01T00:00:00Z",
                        "2025-03-01T00:00:00Z")))
                .andExpect(jsonPath("$[0].frequency").value("month"))
                .andExpect(jsonPath("$[0].data[*].value", contains("1", "1", "0")))
                .andExpect(jsonPath("$[2].data[*].rate", contains(1.0)));
    }

    private ResultActions measure(String key, String more) throws Exception {
        return measures("{\"keys\": [\"" + key + "\"], " + RANGE + (more.isEmpty() ? "" : ", " + more) + "}");
    }

    private static String forServer(String[] keys, String server) {
        var body = new StringBuilder("{\"keys\": [\"" + String.join("\", \"", keys) + "\"], " + RANGE);
        for (var key : keys) {
            body.append(", \"").append(key).append("\": {").append(server).append('}');
        }
        return body.append('}').toString();
    }

    private ResultActions measures(String body) throws Exception {
        return request(MEASURES, body).andExpect(status().isOk());
    }

    private ResultActions dimensions(String body) throws Exception {
        return request(DIMENSIONS, body).andExpect(status().isOk());
    }

    private ResultActions retention(String body) throws Exception {
        return request(RETENTION, body).andExpect(status().isOk());
    }

    private ResultActions request(String path, String body) throws Exception {
        return request(path, body, "admin:read", EnumSet.allOf(Permission.class));
    }

    private ResultActions request(String path, String body, String scope, Set<Permission> permissions) throws Exception {
        return mvc.perform(post("/api/v1/admin/" + path).with(token(scope, permissions))
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private RequestPostProcessor token(String scope, Set<Permission> permissions) {
        var now = Instant.now();
        return opaqueToken().principal(new TokenPrincipal("admin-metrics-test", Optional.of(alice.id()),
                Set.of(scope), now, now.plusSeconds(3600), "admin-metrics-test", permissions));
    }

    /**
     * The cache isn't visible outside its package, and would answer a test with what another one counted.
     */
    private void clearCache() throws Exception {
        var cache = context.getBean("metricsCache");
        var clear = cache.getClass().getDeclaredMethod("clear");
        clear.setAccessible(true);
        clear.invoke(cache);
    }

    private Actor local(String name) {
        return actors.findLocalByUsername(name).orElseGet(() -> actors.createLocalIfAbsent(name, actor -> {}).orElseThrow());
    }

    private Actor remote(String name, String domain, @Nullable String address) {
        var id = UUID.randomUUID();
        var uri = "https://" + domain + "/users/" + name;
        jdbc.sql("""
                        INSERT INTO actor (id, uri, username, domain, inbox_uri, is_local, webfinger, created_at)
                        VALUES (:id, :uri, :name, :domain, :inbox, FALSE, :address, '2025-01-01T00:00:00Z')
                        """)
                .param("id", id).param("uri", uri).param("name", name).param("domain", domain)
                .param("inbox", uri + "/inbox").param("address", address).update();
        return actors.findById(id).orElseThrow();
    }

    private void createdAt(Actor actor, String at) {
        jdbc.sql("UPDATE local_account SET created_at = :at WHERE actor_id = :id")
                .param("at", OffsetDateTime.parse(at)).param("id", actor.id()).update();
    }

    private void used(Actor actor, LocalDate day) {
        jdbc.sql("INSERT INTO account_use_day (actor_id, day) VALUES (:id, :day)")
                .param("id", actor.id()).param("day", day).update();
    }

    private void language(Actor actor, String language) {
        jdbc.sql("INSERT INTO posting_default (actor_id, quote_policy, language) VALUES (:id, 'public', :language)")
                .param("id", actor.id()).param("language", language).update();
    }

    private UUID stored(Actor author, String at, @Nullable String language) {
        return stored(author, at, language, "public");
    }

    private UUID stored(Actor author, String at, @Nullable String language, String visibility) {
        var published = OffsetDateTime.parse(at);
        var id = Ids.timeOrdered(published.toInstant());
        jdbc.sql("""
                        INSERT INTO status (id, uri, actor_id, text, content, language, visibility, published_at)
                        VALUES (:id, :uri, :author, 'Hi', 'Hi', :language, :visibility, :at)
                        """)
                .param("id", id).param("uri", "https://statuses.example/" + id).param("author", author.id())
                .param("language", language).param("visibility", visibility).param("at", published).update();
        return id;
    }

    private void tagged(Actor author, String at, @Nullable String language, String visibility) {
        jdbc.sql("INSERT INTO status_tag (status_id, name) VALUES (:id, 'cats')")
                .param("id", stored(author, at, language, visibility)).update();
    }

    private void boost(Actor actor, UUID status, String at) {
        jdbc.sql("UPDATE status SET reblog_of_id = :status WHERE id = :id")
                .param("status", status).param("id", stored(actor, at, null)).update();
    }

    private void reply(Actor actor, UUID parent, Actor parentAuthor, String at) {
        jdbc.sql("UPDATE status SET reply = TRUE, in_reply_to_id = :parent, in_reply_to_account_id = :author WHERE id = :id")
                .param("parent", parent).param("author", parentAuthor.id()).param("id", stored(actor, at, null)).update();
    }

    private void like(Actor actor, UUID status, String at) {
        var id = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO status_like (id, actor_id, status_id, activity_uri, activity_at)
                        VALUES (:id, :actor, :status, :uri, :at)
                        """)
                .param("id", id).param("actor", actor.id()).param("status", status)
                .param("uri", "https://likes.example/" + id).param("at", OffsetDateTime.parse(at)).update();
    }

    private void follow(Actor follower, Actor followed, String at, String state) {
        jdbc.sql("""
                        INSERT INTO follow (id, follower_id, followed_id, state, created_at)
                        VALUES (:id, :follower, :followed, :state, :at)
                        """)
                .param("id", UUID.randomUUID()).param("follower", follower.id()).param("followed", followed.id())
                .param("state", state).param("at", OffsetDateTime.parse(at)).update();
    }

    private void report(Actor reporter, Actor target, String filed, @Nullable String resolved) {
        jdbc.sql("""
                        INSERT INTO report (id, reporter_id, target_id, category, created_at, updated_at, resolved_at)
                        VALUES (:id, :reporter, :target, 'other', :filed, :filed, :resolved)
                        """)
                .param("id", UUID.randomUUID()).param("reporter", reporter.id()).param("target", target.id())
                .param("filed", OffsetDateTime.parse(filed))
                .param("resolved", resolved == null ? null : OffsetDateTime.parse(resolved),
                        java.sql.Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
    }

    private void attachment(Actor author, UUID status, String at, long size, boolean kept) {
        jdbc.sql("""
                        INSERT INTO media_attachment (id, account_id, status_id, type, file_name, file_size, remote_url, created_at)
                        VALUES (:id, :author, :status, 'image', :file, :size, 'https://social.example/cat.png', :at)
                        """)
                .param("id", UUID.randomUUID()).param("author", author.id()).param("status", status)
                .param("file", kept ? UUID.randomUUID() + ".webp" : null).param("size", size)
                .param("at", OffsetDateTime.parse(at)).update();
    }
}
