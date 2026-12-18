package dev.biribiri.elysium.auth.internal;

import dev.biribiri.elysium.RecordingMailer;
import dev.biribiri.elysium.TestOAuth;
import dev.biribiri.elysium.TestcontainersConfiguration;
import dev.biribiri.elysium.actor.ActorService;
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

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Resetting a forgotten password with a link emailed from the login page, or from {@code POST /auth/password}.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class PasswordResetIntegrationTests {

    private static final String PASSWORD = "a long enough password";
    private static final String NEW_PASSWORD = "another long enough password";
    private static final String VERIFY = "/password-reset/verify";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ActorService actors;

    @Autowired
    private LocalAccounts accounts;

    @Autowired
    private PasswordResets resets;

    @Autowired
    private RecordingMailer mailer;

    @Autowired
    private JdbcClient jdbc;

    @Test
    void theLoginPageLinksToIt() throws Exception {
        mockMvc.perform(get("/login"))
                .andExpect(content().string(containsString("href=\"/password-reset\"")));
        mockMvc.perform(get("/password-reset")).andExpect(status().isOk());
    }

    @Test
    void theLinkSetsANewPasswordAndEndsSessionsAndApps() throws Exception {
        var username = newUsername();
        var actorId = account(username);
        var email = username + "@mail.example";
        setEmail(actorId, email);
        var session = TestOAuth.logIn(mockMvc, username, PASSWORD);
        var token = TestOAuth.userToken(mockMvc, TestOAuth.registerApp(mockMvc, "read"), session, "read");

        // Case doesn't matter, as it doesn't when signing up.
        mockMvc.perform(post("/password-reset").with(csrf()).param("email", " " + email.toUpperCase() + " "))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("If an account has the address")));
        var link = sentToken(email);
        assertThat(mailer.sentTo(email).getLast().body()).contains("@" + username, VERIFY + "?token=");

        // Opening the link changes nothing, since mail scanners open links.
        mockMvc.perform(get(VERIFY).param("token", link))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("@" + username)));
        mockMvc.perform(get(VERIFY).param("token", link)).andExpect(status().isOk());
        assertThat(accounts.passwordMatches(actorId, PASSWORD)).isTrue();

        reset(link, NEW_PASSWORD, NEW_PASSWORD).andExpect(redirectedUrl("/login?passwordReset"));

        assertThat(accounts.passwordMatches(actorId, NEW_PASSWORD)).isTrue();
        assertThat(accounts.passwordMatches(actorId, PASSWORD)).isFalse();
        mockMvc.perform(get("/settings/password").accept(MediaType.TEXT_HTML).session(session))
                .andExpect(redirectedUrl("/login"));
        mockMvc.perform(get("/api/v1/accounts/verify_credentials").header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/login").param("passwordReset", ""))
                .andExpect(content().string(containsString("Your password is changed")));

        // A link works once.
        mockMvc.perform(get(VERIFY).param("token", link)).andExpect(status().isNotFound());
        reset(link, PASSWORD, PASSWORD).andExpect(status().isNotFound());
        assertThat(accounts.passwordMatches(actorId, NEW_PASSWORD)).isTrue();
    }

    @Test
    void anUnusablePasswordKeepsTheLink() throws Exception {
        var username = newUsername();
        var actorId = account(username);
        var email = username + "@mail.example";
        setEmail(actorId, email);
        var link = requestThroughApi(email);

        reset(link, "short", "short")
                .andExpect(status().isUnprocessableContent())
                .andExpect(content().string(containsString("8 to 128 characters")));
        reset(link, NEW_PASSWORD, NEW_PASSWORD + "!")
                .andExpect(status().isUnprocessableContent())
                .andExpect(content().string(containsString("match")));
        reset(link, NEW_PASSWORD, NEW_PASSWORD).andExpect(redirectedUrl("/login?passwordReset"));
    }

    @Test
    void aNewerLinkReplacesTheOlderOne() throws Exception {
        var username = newUsername();
        var actorId = account(username);
        var email = username + "@mail.example";
        setEmail(actorId, email);

        var first = requestThroughApi(email);
        var second = requestThroughApi(email);
        assertThat(second).isNotEqualTo(first);

        reset(first, NEW_PASSWORD, NEW_PASSWORD).andExpect(status().isNotFound());
        reset(second, NEW_PASSWORD, NEW_PASSWORD).andExpect(redirectedUrl("/login?passwordReset"));
    }

    @Test
    void anExpiredLinkDoesNothing() throws Exception {
        var username = newUsername();
        var actorId = account(username);
        var email = username + "@mail.example";
        setEmail(actorId, email);
        var link = requestThroughApi(email);
        jdbc.sql("UPDATE password_reset SET created_at = now() - interval '61 minutes' WHERE actor_id = :actorId")
                .param("actorId", actorId)
                .update();

        mockMvc.perform(get(VERIFY).param("token", link))
                .andExpect(status().isNotFound())
                .andExpect(content().string(containsString("expired")));
        reset(link, NEW_PASSWORD, NEW_PASSWORD).andExpect(status().isNotFound());
        assertThat(accounts.passwordMatches(actorId, PASSWORD)).isTrue();

        resets.removeExpired();
        assertThat(jdbc.sql("SELECT count(*) FROM password_reset WHERE actor_id = :actorId")
                .param("actorId", actorId)
                .query(Integer.class)
                .single()).isZero();
    }

    @Test
    void changingThePasswordAnotherWayStopsTheLink() throws Exception {
        var username = newUsername();
        var actorId = account(username);
        var email = username + "@mail.example";
        setEmail(actorId, email);
        var link = requestThroughApi(email);

        accounts.resetPassword(actorId, "a third long enough password");

        reset(link, NEW_PASSWORD, NEW_PASSWORD).andExpect(status().isNotFound());
    }

    @Test
    void theAnswerIsTheSameWhenNothingIsSent() throws Exception {
        var suspended = newUsername();
        var suspendedId = account(suspended);
        setEmail(suspendedId, suspended + "@mail.example");
        jdbc.sql("UPDATE actor SET suspended_at = now() WHERE id = :id").param("id", suspendedId).update();

        var disabled = newUsername();
        var disabledId = account(disabled);
        setEmail(disabledId, disabled + "@mail.example");
        accounts.setDisabled(disabledId, true);

        var unknown = newUsername() + "@mail.example";
        for (var email : new String[]{suspended + "@mail.example", disabled + "@mail.example", unknown}) {
            mockMvc.perform(post("/auth/password").param("email", email)).andExpect(status().isNoContent());
            mockMvc.perform(post("/password-reset").with(csrf()).param("email", email)).andExpect(status().isOk());
        }
        mockMvc.perform(post("/auth/password")).andExpect(status().isNoContent());
        mockMvc.perform(post("/auth/password").param("email", "not an address")).andExpect(status().isNoContent());
        resets.awaitSending();

        assertThat(mailer.sentTo(suspended + "@mail.example")).isEmpty();
        assertThat(mailer.sentTo(disabled + "@mail.example")).isEmpty();
        assertThat(mailer.sentTo(unknown)).isEmpty();
    }

    @Test
    void anAccountSuspendedAfterAskingCantUseTheLink() throws Exception {
        var username = newUsername();
        var actorId = account(username);
        var email = username + "@mail.example";
        setEmail(actorId, email);
        var link = requestThroughApi(email);
        jdbc.sql("UPDATE actor SET suspended_at = now() WHERE id = :id").param("id", actorId).update();

        reset(link, NEW_PASSWORD, NEW_PASSWORD).andExpect(status().isNotFound());
        assertThat(accounts.passwordMatches(actorId, PASSWORD)).isTrue();
    }

    @Test
    void theApiNeedsNoCsrfTokenAndAllowsOtherOrigins() throws Exception {
        mockMvc.perform(post("/auth/password")
                        .param("email", newUsername() + "@mail.example")
                        .header(HttpHeaders.ORIGIN, "https://frontend.example"))
                .andExpect(status().isNoContent())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "*"));
    }

    @Test
    void theWebFormChecksTheAddress() throws Exception {
        mockMvc.perform(post("/password-reset").with(csrf()).param("email", "not an address"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(content().string(containsString("Enter a valid email address.")));
        mockMvc.perform(post("/password-reset").param("email", "someone@mail.example"))
                .andExpect(status().isForbidden());
    }

    @Test
    void nodeInfoSaysEmailCanBeSent() throws Exception {
        mockMvc.perform(get("/nodeinfo/2.1")).andExpect(jsonPath("$.metadata.mailerEnabled").value(true));
    }

    private String requestThroughApi(String email) throws Exception {
        mockMvc.perform(post("/auth/password").param("email", email)).andExpect(status().isNoContent());
        return sentToken(email);
    }

    private String sentToken(String email) throws InterruptedException {
        resets.awaitSending();
        return mailer.lastTokenSentTo(email);
    }

    private ResultActions reset(String token, String password, String confirmation) throws Exception {
        return mockMvc.perform(post(VERIFY).with(csrf())
                .param("token", token)
                .param("newPassword", password)
                .param("confirmation", confirmation));
    }

    private void setEmail(UUID actorId, String email) {
        jdbc.sql("UPDATE account_credential SET email = :email WHERE actor_id = :actorId")
                .param("email", email)
                .param("actorId", actorId)
                .update();
    }

    private UUID account(String username) {
        accounts.createAccount(username, PASSWORD).orElseThrow();
        return actors.findLocalByUsername(username).orElseThrow().id();
    }

    private static String newUsername() {
        return "u" + UUID.randomUUID().toString().replace("-", "").substring(0, 25);
    }
}
