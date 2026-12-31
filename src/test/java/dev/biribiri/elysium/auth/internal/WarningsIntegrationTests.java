package dev.biribiri.elysium.auth.internal;

import com.jayway.jsonpath.JsonPath;
import dev.biribiri.elysium.RecordingMailer;
import dev.biribiri.elysium.TestAccounts;
import dev.biribiri.elysium.TestOAuth;
import dev.biribiri.elysium.TestcontainersConfiguration;
import dev.biribiri.elysium.actor.Actor;
import dev.biribiri.elysium.actor.ActorDataRemoval;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.actor.RemoteActorProfile;
import dev.biribiri.elysium.auth.AccountActionRefusedException;
import dev.biribiri.elysium.auth.StaffAction;
import dev.biribiri.elysium.content.NewStatus;
import dev.biribiri.elysium.content.Status;
import dev.biribiri.elysium.content.StatusService;
import dev.biribiri.elysium.content.Visibility;
import dev.biribiri.elysium.moderation.AccountWarning;
import dev.biribiri.elysium.moderation.Report;
import dev.biribiri.elysium.moderation.ReportCategory;
import dev.biribiri.elysium.moderation.Reports;
import dev.biribiri.elysium.moderation.WarningAction;
import dev.biribiri.elysium.moderation.WarningAppeal;
import dev.biribiri.elysium.moderation.Warnings;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Warnings from staff, how accounts hear about them, and appealing them.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class WarningsIntegrationTests {

    private static final String PASSWORD = "a long enough password";
    private static final String API = "/api/v1/admin/accounts/";
    private static final Duration WAIT = Duration.ofSeconds(20);

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcClient jdbc;
    @Autowired
    private ActorService actors;
    @Autowired
    private LocalAccounts accounts;
    @Autowired
    private AccountModeration moderation;
    @Autowired
    private Warnings warnings;
    @Autowired
    private Reports reports;
    @Autowired
    private StatusService statuses;
    @Autowired
    private RecordingMailer mailer;
    @Autowired
    private List<ActorDataRemoval> removals;

    private Actor admin;
    private Actor user;

    @BeforeEach
    void setUp() {
        admin = account();
        TestAccounts.makeAdmin(jdbc, admin.id());
        user = account();
    }

    // Warning

    @Test
    void aWarningIsNotifiedInEveryNotificationsApi() throws Exception {
        act(user, "{\"type\":\"none\",\"text\":\" Be nice \"}").andExpect(status().isOk()).andExpect(content().json("{}"));

        var token = token(user, "read");
        await().atMost(WAIT).untilAsserted(() -> mockMvc.perform(authorized("/api/v1/notifications", token))
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].type").value("moderation_warning"))
                .andExpect(jsonPath("$[0].account.id").value(user.id().toString()))
                .andExpect(jsonPath("$[0].moderation_warning.id").isString())
                .andExpect(jsonPath("$[0].moderation_warning.action").value("none"))
                .andExpect(jsonPath("$[0].moderation_warning.text").value("Be nice"))
                .andExpect(jsonPath("$[0].moderation_warning.status_ids").isEmpty())
                .andExpect(jsonPath("$[0].moderation_warning.target_account.id").value(user.id().toString()))
                .andExpect(jsonPath("$[0].moderation_warning.appeal").isEmpty())
                .andExpect(jsonPath("$[0].moderation_warning.created_at").isString()));
        var groups = mockMvc.perform(authorized("/api/v2/notifications", token))
                .andExpect(jsonPath("$.notification_groups[0].type").value("moderation_warning"))
                .andExpect(jsonPath("$.notification_groups[0].moderation_warning.text").value("Be nice"))
                .andReturn().getResponse().getContentAsString();
        mockMvc.perform(authorized("/api/v2/notifications/"
                        + JsonPath.<String>read(groups, "$.notification_groups[0].group_key"), token))
                .andExpect(jsonPath("$.notification_groups[0].moderation_warning.action").value("none"));

        warnings.appeal(onlyWarning(user).id(), "I was");
        mockMvc.perform(authorized("/api/v1/notifications", token))
                .andExpect(jsonPath("$[0].moderation_warning.appeal.text").value("I was"))
                .andExpect(jsonPath("$[0].moderation_warning.appeal.state").value("pending"));
    }

    @ParameterizedTest
    @EnumSource(value = WarningAction.class, mode = EnumSource.Mode.EXCLUDE, names = "DELETE_STATUSES")
    void eachActionIsDoneAndRecordedAndApprovingAnAppealUndoesIt(WarningAction action) throws Exception {
        act(user, "{\"type\":\"" + action.value() + "\"}").andExpect(status().isOk());

        assertThat(isDone(action)).isEqualTo(action != WarningAction.NONE);
        var warning = onlyWarning(user);
        assertThat(warning.action()).isEqualTo(action);
        assertThat(warning.issuedBy()).isEqualTo(admin.id());

        warnings.appeal(warning.id(), "Please");
        assertThat(moderation.decideAppeal(warning.id(), true, admin.id())).isTrue();
        assertThat(isDone(action)).isFalse();
        assertThat(appeal(warning).state()).isEqualTo("approved");
        assertThat(moderation.decideAppeal(warning.id(), false, admin.id())).isFalse();
        assertThat(appeal(warning).state()).isEqualTo("approved");
    }

    @Test
    void notNotifyingStillRecordsTheWarning() throws Exception {
        setEmail(user);
        act(user, "{\"type\":\"none\",\"text\":\"Quiet\",\"send_email_notification\":false}").andExpect(status().isOk());
        act(user, "{\"type\":\"none\",\"text\":\"Loud\"}").andExpect(status().isOk());

        // The second one shows that the first would have arrived by now.
        await().atMost(WAIT).untilAsserted(() -> assertThat(mailer.sentTo(email(user))).hasSize(1));
        assertThat(mailer.sentTo(email(user)).getFirst().body()).contains("Loud");
        assertThat(warnings.listAbout(user.id())).extracting(AccountWarning::text).containsExactly("Loud", "Quiet");
        await().atMost(WAIT).untilAsserted(() -> assertThat(notifications(user)).isEqualTo(1));
    }

    @Test
    void aReportIsResolvedAndItsStatusesAreNamed() throws Exception {
        var status = publish(user);
        var report = report(user, status);
        var other = report(user, publish(user));

        act(user, "{\"type\":\"silence\",\"report_id\":\"" + report.id() + "\"}").andExpect(status().isOk());

        assertThat(onlyWarning(user).statusIds()).containsExactly(status.id());
        var resolved = reports.find(report.id()).orElseThrow();
        assertThat(resolved.isResolved()).isTrue();
        assertThat(resolved.resolvedBy()).isEqualTo(admin.id());
        assertThat(reports.find(other.id()).orElseThrow().isResolved()).isFalse();
    }

    @Test
    void whatCantBeDoneInFullIsntDoneAtAll() throws Exception {
        var aboutSomeoneElse = report(admin, publish(admin));

        act(user, "{\"type\":\"suspend\",\"report_id\":\"" + aboutSomeoneElse.id() + "\"}")
                .andExpect(status().isUnprocessableContent());
        act(user, "{\"type\":\"suspend\",\"report_id\":\"" + UUID.randomUUID() + "\"}").andExpect(status().isNotFound());
        act(user, "{\"type\":\"suspend\",\"text\":\"" + "x".repeat(2001) + "\"}")
                .andExpect(status().isUnprocessableContent());
        act(user, "{\"type\":\"suspend\",\"warning_preset_id\":\"1\"}").andExpect(status().isUnprocessableContent());

        assertThat(isDone(WarningAction.SUSPEND)).isFalse();
        assertThat(warnings.listAbout(user.id())).isEmpty();
        assertThat(reports.find(aboutSomeoneElse.id()).orElseThrow().isResolved()).isFalse();
    }

    @Test
    void aRoleThatCantHandleReportsCantResolveThemByActing() throws Exception {
        var report = report(user, publish(user));
        jdbc.sql("""
                        INSERT INTO account_role (id, name, position, permissions)
                        VALUES (:id, :id, 20, '{MANAGE_USERS}')
                        """).param("id", "w" + admin.id()).update();
        jdbc.sql("UPDATE account_credential SET role_id = :role WHERE actor_id = :id")
                .param("role", "w" + admin.id()).param("id", admin.id()).update();

        act(user, "{\"type\":\"none\",\"report_id\":\"" + report.id() + "\"}").andExpect(status().isForbidden());
        mockMvc.perform(post("/admin/accounts/" + user.id() + "/warn").session(logIn(admin)).with(csrf())
                        .param("action", "none").param("report", report.id().toString()))
                .andExpect(status().isForbidden());

        assertThat(reports.find(report.id()).orElseThrow().isResolved()).isFalse();
        assertThat(warnings.listAbout(user.id())).isEmpty();
    }

    @Test
    void onlyOthersWhoseRoleRanksBelowCanBeWarned() throws Exception {
        act(admin, "{\"type\":\"none\"}").andExpect(status().isForbidden());

        var moderator = account();
        jdbc.sql("UPDATE account_credential SET role_id = 'moderator' WHERE actor_id = :id")
                .param("id", moderator.id()).update();
        assertThatThrownBy(() -> moderation.act(admin.id(), new StaffAction(WarningAction.NONE, null, null, true),
                Optional.of(moderator.id()))).isInstanceOf(AccountActionRefusedException.class);

        assertThat(warnings.listAbout(admin.id())).isEmpty();
    }

    @Test
    void aRemoteAccountIsActedOnButNotWarned() throws Exception {
        var domain = "w" + UUID.randomUUID() + ".example";
        var uri = URI.create("https://" + domain + "/users/bob");
        var remote = actors.upsertRemote(
                new RemoteActorProfile(uri, "bob", domain, URI.create(uri + "/inbox"), null, null, null, null));

        act(remote, "{\"type\":\"none\"}").andExpect(status().isForbidden());
        act(remote, "{\"type\":\"silence\",\"text\":\"Ignored\"}").andExpect(status().isOk());

        assertThat(actors.limitedByAdminAmong(List.of(remote.id()))).contains(remote.id());
        assertThat(warnings.listAbout(remote.id())).isEmpty();
    }

    @Test
    void theFormWarnsAndKeepsWhatWasTypedWhenItsRefused() throws Exception {
        var session = logIn(admin);
        var report = report(user, publish(user));
        var path = "/admin/accounts/" + user.id() + "/warn";

        mockMvc.perform(get("/admin/reports/" + report.id()).session(session))
                .andExpect(content().string(containsString(path + "?report=" + report.id())));
        mockMvc.perform(get("/admin/accounts").param("username", user.username()).session(session))
                .andExpect(content().string(containsString(path)));
        mockMvc.perform(get(path).param("report", report.id().toString()).session(session))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(report.id().toString())));
        mockMvc.perform(post(path).session(session).with(csrf()).param("action", "silence")
                        .param("text", "Too long " + "x".repeat(2000)))
                .andExpect(status().isUnprocessableContent())
                .andExpect(content().string(containsString("Too long")));
        mockMvc.perform(post(path).session(session).with(csrf()).param("action", "delete_statuses"))
                .andExpect(status().isBadRequest());
        assertThat(isDone(WarningAction.SILENCE)).isFalse();

        mockMvc.perform(post(path).session(session).with(csrf()).param("action", "silence").param("text", "One\r\nTwo")
                        .param("notify", "true").param("report", report.id().toString()))
                .andExpect(redirectedUrl("/admin/reports/" + report.id()));

        assertThat(isDone(WarningAction.SILENCE)).isTrue();
        assertThat(onlyWarning(user).text()).isEqualTo("One\nTwo");
        assertThat(reports.find(report.id()).orElseThrow().isResolved()).isTrue();
    }

    @Test
    void deletingAnAccountRemovesItsWarningsAndItsNameFromThoseItGave() throws Exception {
        act(user, "{\"type\":\"none\"}").andExpect(status().isOk());
        await().atMost(WAIT).untilAsserted(() -> assertThat(notifications(user)).isEqualTo(1));
        var warning = onlyWarning(user);

        removals.forEach(removal -> removal.removeForDeleted(admin.id()));
        assertThat(warnings.find(warning.id()).orElseThrow().issuedBy()).isNull();

        removals.forEach(removal -> removal.removeForDeleted(user.id()));
        assertThat(warnings.find(warning.id())).isEmpty();
        assertThat(notifications(user)).isZero();
    }

    // Appealing

    @ParameterizedTest
    @EnumSource(value = WarningAction.class, names = {"SUSPEND", "DISABLE"})
    void someoneWhoCantLogInAppealsThroughTheEmailedLink(WarningAction action) throws Exception {
        setEmail(user);
        setEmail(admin);
        act(user, "{\"type\":\"" + action.value() + "\",\"text\":\"Spam\"}").andExpect(status().isOk());
        await().atMost(WAIT).untilAsserted(() -> assertThat(mailer.sentTo(email(user))).hasSize(1));
        assertThat(mailer.sentTo(email(user)).getFirst().body()).contains("@" + user.username(), "Spam", "/appeal?token=");
        var link = mailer.lastTokenSentTo(email(user));

        mockMvc.perform(get("/appeal").param("token", link))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Spam")))
                .andExpect(content().string(containsString("name=\"_csrf\"")));
        assertThat(onlyWarning(user).appeal()).isNull();
        mockMvc.perform(post("/appeal").with(csrf()).param("token", link).param("text", " "))
                .andExpect(status().isUnprocessableContent());
        mockMvc.perform(post("/appeal").param("token", link).param("text", "No CSRF token"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/appeal").with(csrf()).param("token", link).param("text", "It wasn't me"))
                .andExpect(redirectedUrl("/appeal?token=" + link));
        mockMvc.perform(post("/appeal").with(csrf()).param("token", link).param("text", "Again"))
                .andExpect(status().isUnprocessableContent());
        mockMvc.perform(get("/appeal").param("token", link))
                .andExpect(content().string(containsString("answered it yet")));

        await().atMost(WAIT).untilAsserted(() -> assertThat(mailer.sentTo(email(admin))).hasSize(1));
        assertThat(mailer.sentTo(email(admin)).getFirst().body()).contains(user.username(), "/admin/appeals");

        var session = logIn(admin);
        mockMvc.perform(get("/admin").session(session)).andExpect(content().string(containsString("waiting)")));
        mockMvc.perform(get("/admin/appeals").session(session))
                .andExpect(content().string(containsString("It wasn")))
                .andExpect(content().string(containsString(user.username())));
        var warning = onlyWarning(user);
        mockMvc.perform(post("/admin/appeals/" + warning.id() + "/approve").session(session).with(csrf()))
                .andExpect(redirectedUrl("/admin/appeals"));
        mockMvc.perform(post("/admin/appeals/" + warning.id() + "/reject").session(session).with(csrf()))
                .andExpect(status().isUnprocessableContent());

        assertThat(isDone(action)).isFalse();
        await().atMost(WAIT).untilAsserted(() -> assertThat(mailer.sentTo(email(user))).hasSize(2));
        assertThat(mailer.sentTo(email(user)).getLast().subject()).contains("approved");
        logIn(user);
        await().atMost(WAIT).untilAsserted(() -> mockMvc.perform(
                        authorized("/api/v1/notifications", token(user, "read")))
                .andExpect(jsonPath("$[0].moderation_warning.action").value(action.value())));
    }

    @Test
    void aWarningCanBeAppealedFor20Days() throws Exception {
        setEmail(user);
        act(user, "{\"type\":\"none\"}").andExpect(status().isOk());
        await().atMost(WAIT).untilAsserted(() -> assertThat(mailer.sentTo(email(user))).hasSize(1));
        var link = mailer.lastTokenSentTo(email(user));
        var warning = onlyWarning(user);
        jdbc.sql("UPDATE account_warning SET created_at = created_at - INTERVAL '20 days' WHERE id = :id")
                .param("id", warning.id()).update();

        mockMvc.perform(get("/appeal").param("token", link)).andExpect(status().isNotFound());
        mockMvc.perform(post("/appeal").with(csrf()).param("token", link).param("text", "Late"))
                .andExpect(status().isNotFound());
        var session = logIn(user);
        mockMvc.perform(get("/settings/warnings/" + warning.id()).session(session))
                .andExpect(content().string(containsString("too late")));
        mockMvc.perform(post("/settings/warnings/" + warning.id() + "/appeal").session(session).with(csrf())
                        .param("text", "Late"))
                .andExpect(status().isUnprocessableContent());
        mockMvc.perform(get("/appeal").param("token", "made-up")).andExpect(status().isNotFound());
        mockMvc.perform(get("/appeal")).andExpect(status().isNotFound());

        assertThat(onlyWarning(user).appeal()).isNull();
    }

    @Test
    void peopleReadAndAppealOnlyTheirOwnWarnings() throws Exception {
        act(user, "{\"type\":\"none\",\"text\":\"For you alone\"}").andExpect(status().isOk());
        var path = "/settings/warnings/" + onlyWarning(user).id();
        var other = logIn(account());

        mockMvc.perform(get(path).accept(MediaType.TEXT_HTML)).andExpect(redirectedUrl("/login"));
        mockMvc.perform(get(path).session(other)).andExpect(status().isNotFound());
        mockMvc.perform(post(path + "/appeal").session(other).with(csrf()).param("text", "Mine now"))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/settings/warnings").session(other))
                .andExpect(content().string(containsString("You have no warnings")));

        var session = logIn(user);
        mockMvc.perform(get("/settings/warnings").session(session)).andExpect(content().string(containsString(path)));
        mockMvc.perform(get("/disputes/strikes").session(session)).andExpect(redirectedUrl("/settings/warnings"));
        mockMvc.perform(get(path.replace("/settings/warnings", "/disputes/strikes")).session(session))
                .andExpect(redirectedUrl(path));
        mockMvc.perform(get(path).session(session)).andExpect(content().string(containsString("For you alone")));
        mockMvc.perform(post(path + "/appeal").session(session).with(csrf()).param("text", "Unfair"))
                .andExpect(redirectedUrl(path));
        mockMvc.perform(get(path).session(session))
                .andExpect(content().string(containsString("Unfair")))
                .andExpect(content().string(not(containsString("<textarea"))));
    }

    @Test
    void rejectingChangesNothingAndNobodyDecidesOnTheirOwnAppeal() throws Exception {
        var otherAdmin = account();
        TestAccounts.makeAdmin(jdbc, otherAdmin.id());
        moderation.act(otherAdmin.id(), new StaffAction(WarningAction.SILENCE, null, null, false), Optional.of(admin.id()));
        var warning = onlyWarning(otherAdmin);
        warnings.appeal(warning.id(), "I disagree");

        assertThatThrownBy(() -> moderation.decideAppeal(warning.id(), true, otherAdmin.id()))
                .isInstanceOf(AccountActionRefusedException.class);
        assertThat(appeal(warning).isPending()).isTrue();
        mockMvc.perform(get("/admin/appeals").session(logIn(user))).andExpect(status().isForbidden());

        assertThat(moderation.decideAppeal(warning.id(), false, admin.id())).isTrue();
        assertThat(appeal(warning).state()).isEqualTo("rejected");
        assertThat(actors.limitedByAdminAmong(List.of(otherAdmin.id()))).contains(otherAdmin.id());
    }

    private ResultActions act(Actor target, String body) throws Exception {
        return mockMvc.perform(post(API + target.id() + "/action")
                .header("Authorization", "Bearer " + token(admin, "admin:write:accounts"))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private boolean isDone(WarningAction action) {
        var ids = List.of(user.id());
        return switch (action) {
            case SUSPEND -> actors.findById(user.id()).orElseThrow().isSuspended();
            case SILENCE -> !actors.limitedByAdminAmong(ids).isEmpty();
            case SENSITIVE -> !actors.sensitizedAmong(ids).isEmpty();
            case DISABLE -> !accounts.disabledAmong(ids).isEmpty();
            case NONE, DELETE_STATUSES -> false;
        };
    }

    private AccountWarning onlyWarning(Actor account) {
        var found = warnings.listAbout(account.id());
        assertThat(found).hasSize(1);
        return found.getFirst();
    }

    private WarningAppeal appeal(AccountWarning warning) {
        var appeal = warnings.find(warning.id()).orElseThrow().appeal();
        assertThat(appeal).isNotNull();
        return Objects.requireNonNull(appeal);
    }

    private long notifications(Actor account) {
        return jdbc.sql("SELECT count(*) FROM notification WHERE recipient_id = :id AND type = 'moderation_warning'")
                .param("id", account.id()).query(Long.class).single();
    }

    private Report report(Actor target, Status status) {
        return reports.file(account().id(), target, List.of(status), null, ReportCategory.SPAM, List.of(), false);
    }

    private Status publish(Actor author) {
        return statuses.create(author.id(), new NewStatus("Hello", "", null, Visibility.PUBLIC, false, null));
    }

    private Actor account() {
        var username = "w" + UUID.randomUUID().toString().replace("-", "").substring(0, 25);
        accounts.createAccount(username, PASSWORD).orElseThrow();
        return actors.findLocalByUsername(username).orElseThrow();
    }

    private static String email(Actor account) {
        return account.username() + "@mail.example";
    }

    private void setEmail(Actor account) {
        jdbc.sql("UPDATE account_credential SET email = :email WHERE actor_id = :id")
                .param("email", email(account)).param("id", account.id()).update();
    }

    private MockHttpSession logIn(Actor account) throws Exception {
        return TestOAuth.logIn(mockMvc, account.username(), PASSWORD);
    }

    private @Nullable String lastToken;
    private @Nullable String lastTokenFor;

    /**
     * Logging in is slow because of Argon2, so the last token is kept for the next request like it.
     */
    private String token(Actor account, String scope) throws Exception {
        var key = account.id() + " " + scope;
        var token = lastToken;
        if (token == null || !key.equals(lastTokenFor)) {
            token = TestOAuth.userToken(mockMvc, account.username(), PASSWORD, scope);
            lastToken = token;
            lastTokenFor = key;
        }
        return token;
    }

    private static MockHttpServletRequestBuilder authorized(String path, String token) {
        return get(path).header("Authorization", "Bearer " + token);
    }
}
