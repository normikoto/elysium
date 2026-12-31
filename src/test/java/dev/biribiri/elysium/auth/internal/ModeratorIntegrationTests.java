package dev.biribiri.elysium.auth.internal;

import dev.biribiri.elysium.TestAccounts;
import dev.biribiri.elysium.TestOAuth;
import dev.biribiri.elysium.TestcontainersConfiguration;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.auth.AccountActionRefusedException;
import dev.biribiri.elysium.auth.AccountActions;
import dev.biribiri.elysium.auth.Permission;
import dev.biribiri.elysium.auth.Role;
import dev.biribiri.elysium.auth.RoleBadges;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class ModeratorIntegrationTests {

    private static final String PASSWORD = "a long enough password";
    private static final String ADMIN_SCOPES = "read write admin:read admin:write";
    private static final AtomicInteger nextAccount = new AtomicInteger();

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private LocalAccounts accounts;

    @Autowired
    private ActorService actors;

    @Autowired
    private AccountActions actions;

    @Autowired
    private RoleBadges roleBadges;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @BeforeEach
    void makeSureAnAccountExists() {
        TestAccounts.makeSureAnAccountExists(actors);
    }

    // Pages

    @Test
    void reachesOnlyThePagesItsPermissionsCover() throws Exception {
        var session = logIn(account(Role.MODERATOR_ID));
        var someone = account(Role.USER_ID);

        for (var page : new String[]{"/admin", "/admin/reports", "/admin/accounts", "/admin/sign-ups", "/admin/statuses",
                "/admin/trends"}) {
            mockMvc.perform(get(page).session(session)).andExpect(status().isOk());
        }
        for (var page : new String[]{"/admin/domain-blocks", "/admin/domain-allows", "/admin/ip-blocks",
                "/admin/email-domain-blocks", "/admin/email-blocks", "/admin/bubble",
                "/admin/invites", "/admin/rules", "/admin/announcements", "/admin/branding", "/admin/background", "/admin/custom-emojis",
                "/admin/db-scheduler", "/admin/accounts/" + someone.id() + "/delete"}) {
            mockMvc.perform(get(page).session(session)).andExpect(status().isForbidden());
        }
    }

    @Test
    void theFrontPageLinksOnlyToWhatItCanUse() throws Exception {
        var moderator = logIn(account(Role.MODERATOR_ID));
        var admin = logIn(account(Role.ADMIN_ID));

        mockMvc.perform(get("/admin").session(moderator))
                .andExpect(content().string(containsString("href=\"/admin/reports\"")))
                .andExpect(content().string(not(containsString("href=\"/admin/domain-blocks\""))))
                .andExpect(content().string(not(containsString("href=\"/admin/db-scheduler\""))));
        mockMvc.perform(get("/admin/accounts").session(moderator))
                .andExpect(content().string(not(containsString("/delete\""))));
        mockMvc.perform(get("/admin").session(admin))
                .andExpect(content().string(containsString("href=\"/admin/domain-blocks\"")));
        mockMvc.perform(get("/settings").session(moderator))
                .andExpect(content().string(containsString("href=\"/admin\"")))
                .andExpect(content().string(containsString("Adds the Moderator badge")));
    }

    // Rank

    @Test
    void actsOnlyOnAccountsBelowItsRank() throws Exception {
        var moderator = account(Role.MODERATOR_ID);
        var session = logIn(moderator);
        var user = account(Role.USER_ID);
        var admin = account(Role.ADMIN_ID);
        var otherModerator = account(Role.MODERATOR_ID);

        mockMvc.perform(post("/admin/accounts/" + user.id() + "/limit").with(csrf()).session(session))
                .andExpect(redirectedUrl("/admin/accounts"));
        assertThat(actions.limitedAmong(List.of(user.id()))).containsExactly(user.id());
        for (var target : new Account[]{admin, otherModerator}) {
            for (var action : new String[]{"suspend", "limit", "sensitize", "disable"}) {
                mockMvc.perform(post("/admin/accounts/" + target.id() + "/" + action).with(csrf()).session(session))
                        .andExpect(status().isUnprocessableContent())
                        .andExpect(content().string(containsString("ranks above it")));
            }
        }
        assertThat(actors.findById(admin.id()).orElseThrow().isSuspended()).isFalse();
        assertThat(actions.disabledAmong(List.of(admin.id(), otherModerator.id()))).isEmpty();
    }

    @Test
    void adminsCanStillActOnEachOther() throws Exception {
        var session = logIn(account(Role.ADMIN_ID));
        var other = account(Role.ADMIN_ID);

        mockMvc.perform(post("/admin/accounts/" + other.id() + "/suspend").with(csrf()).session(session))
                .andExpect(redirectedUrl("/admin/accounts"));

        assertThat(actors.findById(other.id()).orElseThrow().isSuspended()).isTrue();
    }

    @Test
    void anActionWaitsForARoleChangeAndThenSeesIt() throws Exception {
        var moderator = account(Role.MODERATOR_ID);
        var target = account(Role.USER_ID);
        var changed = new CountDownLatch(1);
        var commit = new CountDownLatch(1);

        try (var executor = Executors.newFixedThreadPool(2)) {
            // Stands in for set-role, stopped after it's changed the role but before it commits.
            var promotion = executor.submit(() -> new TransactionTemplate(transactionManager).executeWithoutResult(
                    status -> {
                        jdbc.sql("UPDATE account_credential SET role_id = 'admin' WHERE actor_id = :id")
                                .param("id", target.id())
                                .update();
                        changed.countDown();
                        await(commit);
                    }));
            await(changed);
            var suspension = executor.submit(() -> actions.suspend(target.id(), Optional.of(moderator.id())));

            Thread.sleep(500);
            assertThat(suspension.isDone()).isFalse();
            commit.countDown();
            promotion.get(30, TimeUnit.SECONDS);

            assertThatThrownBy(() -> suspension.get(30, TimeUnit.SECONDS))
                    .hasCauseInstanceOf(AccountActionRefusedException.class)
                    .hasMessageContaining("the Admin role");
        }
        assertThat(actors.findById(target.id()).orElseThrow().isSuspended()).isFalse();
    }

    @Test
    void aModeratorDoesNotCountAsTheLastAdmin() {
        var moderator = account(Role.MODERATOR_ID);

        assertThat(actions.activeWith(Permission.MANAGE_ROLES)).doesNotContain(moderator.id());
        assertThat(actions.activeWith(Permission.MANAGE_REPORTS)).contains(moderator.id());
    }

    // API

    @Test
    void itsTokenWorksOnlyWhereItsPermissionsDo() throws Exception {
        var moderator = account(Role.MODERATOR_ID);
        var token = TestOAuth.userToken(mockMvc, moderator.username(), PASSWORD, ADMIN_SCOPES);
        var user = account(Role.USER_ID);
        var admin = account(Role.ADMIN_ID);

        mockMvc.perform(get("/api/v1/admin/reports").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/admin/accounts/" + moderator.id()).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role.name").value("Moderator"));
        mockMvc.perform(get("/api/v1/admin/trends/tags").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/admin/domain_blocks").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
        for (var blocks : List.of("ip_blocks", "email_domain_blocks", "canonical_email_blocks")) {
            mockMvc.perform(get("/api/v1/admin/" + blocks).header("Authorization", "Bearer " + token))
                    .andExpect(status().isForbidden());
        }
        mockMvc.perform(delete("/api/v1/admin/accounts/" + user.id()).header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
        assertThat(actors.findById(user.id()).orElseThrow().isDeleted()).isFalse();

        mockMvc.perform(post("/api/v1/admin/accounts/" + admin.id() + "/action")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("type", "suspend"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value(containsString("ranks above it")));
        mockMvc.perform(post("/api/v1/admin/accounts/" + user.id() + "/action")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("type", "suspend"))
                .andExpect(status().isOk());
        assertThat(actors.findById(user.id()).orElseThrow().isSuspended()).isTrue();
    }

    // Badge

    @Test
    void showsAModeratorBadgeWhenItChoosesTo() throws Exception {
        var moderator = account(Role.MODERATOR_ID);

        mockMvc.perform(get("/api/v1/accounts/" + moderator.id()))
                .andExpect(jsonPath("$.roles").isEmpty());

        roleBadges.setShowsRole(moderator.id(), true);

        mockMvc.perform(get("/api/v1/accounts/" + moderator.id()))
                .andExpect(jsonPath("$.roles[0].id").value("moderator"))
                .andExpect(jsonPath("$.roles[0].name").value("Moderator"))
                .andExpect(jsonPath("$.pleroma.is_admin").value(false))
                .andExpect(jsonPath("$.pleroma.is_moderator").value(true));
        mockMvc.perform(get("/users/" + moderator.username()))
                .andExpect(content().string(containsString("Moderator</span>")));
    }

    // Helpers

    private record Account(UUID id, String username) {
    }

    private Account account(String role) {
        var username = "moderation" + nextAccount.incrementAndGet();
        assertThat(accounts.createAccount(username, PASSWORD)).isPresent();
        var id = actors.findLocalByUsername(username).orElseThrow().id();
        accounts.setRole(id, role);
        return new Account(id, username);
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(30, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private MockHttpSession logIn(Account account) throws Exception {
        return TestOAuth.logIn(mockMvc, account.username(), PASSWORD);
    }
}
