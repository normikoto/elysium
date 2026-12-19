package dev.biribiri.elysium.auth.internal;

import dev.biribiri.elysium.RecordingMailer;
import dev.biribiri.elysium.TestAccounts;
import dev.biribiri.elysium.TestOAuth;
import dev.biribiri.elysium.TestcontainersConfiguration;
import dev.biribiri.elysium.actor.Actor;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.actor.ProfileService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class PleromaAccountIntegrationTests {

    private static final String PASSWORD = "a long enough password";
    private static final String ALIASES = "/api/pleroma/aliases";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private LocalAccounts accounts;
    @Autowired
    private ActorService actors;
    @Autowired
    private ProfileService profiles;
    @Autowired
    private RecordingMailer mailer;
    @Autowired
    private PasswordResets resets;

    @Test
    void needsAUserAndAccountScopes() throws Exception {
        var user = account();
        var read = token(user, "read:accounts");
        mvc.perform(get(ALIASES)).andExpect(status().isUnauthorized());
        mvc.perform(get(ALIASES).header("Authorization", "Bearer " + TestOAuth.appToken(mvc, "read")))
                .andExpect(status().isUnprocessableContent());
        mvc.perform(get(ALIASES).header("Authorization", token(user, "write:accounts")))
                .andExpect(status().isForbidden());
        mvc.perform(get(ALIASES).header("Authorization", read)).andExpect(status().isOk());
        mvc.perform(put(ALIASES).header("Authorization", read)).andExpect(status().isForbidden());
        mvc.perform(post("/api/pleroma/delete_account").header("Authorization", read).param("password", PASSWORD))
                .andExpect(status().isForbidden());
    }

    @Test
    void rejectsInvalidBodiesBeforeChangingTheAccount() throws Exception {
        var user = account();
        var token = token(user, "write:accounts");
        mvc.perform(post("/api/pleroma/delete_account").header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"password\":false}"))
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.error").exists());
        mvc.perform(post("/api/pleroma/delete_account").header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON).content(" ".repeat(4097)))
                .andExpect(status().is(413)).andExpect(jsonPath("$.error").exists());
        assertThat(actors.findLocalById(user.id())).isPresent();
    }

    @Test
    void passwordChangeRevokesTheCallingAppToo() throws Exception {
        var user = account();
        var token = token(user, "read write");
        changePassword(token, "wrong", "new password").andExpect(jsonPath("$.error").value("Incorrect password."));
        changePassword(token, PASSWORD, "mismatch").andExpect(jsonPath("$.error").exists());
        changePassword(token, PASSWORD, "new password").andExpect(jsonPath("$.status").value("success"));
        assertThat(accounts.passwordMatches(user.id(), "new password")).isTrue();
        mvc.perform(get(ALIASES).header("Authorization", token)).andExpect(status().isUnauthorized());
    }

    private ResultActions changePassword(String token, String password, String confirmation) throws Exception {
        return mvc.perform(multipart("/api/pleroma/change_password").header("Authorization", token)
                        .param("password", password).param("new_password", "new password")
                        .param("new_password_confirmation", confirmation))
                .andExpect(status().isOk());
    }

    @Test
    void deletionRequiresThePassword() throws Exception {
        TestAccounts.makeSureAnAccountExists(actors);
        var user = account();
        var token = token(user, "write:accounts");
        mvc.perform(post("/api/pleroma/delete_account").header("Authorization", token).param("password", "wrong"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.error").value("Incorrect password."));
        assertThat(actors.findLocalById(user.id())).isPresent();
        mvc.perform(post("/api/pleroma/delete_account").header("Authorization", token).param("password", PASSWORD))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("success"));
        assertThat(actors.findLocalById(user.id())).isEmpty();
    }

    @Test
    void aliasesRoundTripAndAllowAMoveOnlyWithThePassword() throws Exception {
        var old = account();
        var target = account();
        var from = token(old, "write");
        var to = token(target, "read write");
        var alias = "{\"alias\":\"" + old.address() + "\"}";
        move(from, target, PASSWORD).andExpect(jsonPath("$.error").exists());
        mvc.perform(put(ALIASES).header("Authorization", to).contentType(MediaType.APPLICATION_JSON).content(alias))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("success"));
        mvc.perform(put(ALIASES).header("Authorization", to).contentType(MediaType.APPLICATION_JSON).content(alias))
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.error").exists());
        mvc.perform(get(ALIASES).header("Authorization", to)).andExpect(jsonPath("$.aliases[0]").value(old.address()));
        move(from, target, "wrong").andExpect(jsonPath("$.error").value("Incorrect password."));
        assertThat(profiles.find(old.id()).movedTo()).isNull();
        move(from, target, PASSWORD).andExpect(jsonPath("$.status").value("success"));
        assertThat(profiles.find(old.id()).movedTo()).isEqualTo(target.uri());
        mvc.perform(delete(ALIASES).header("Authorization", to).contentType(MediaType.APPLICATION_JSON).content(alias))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("success"));
        mvc.perform(get(ALIASES).header("Authorization", to)).andExpect(jsonPath("$.aliases").isEmpty());
    }

    private ResultActions move(String token, Actor target, String password) throws Exception {
        return mvc.perform(post("/api/pleroma/move_account").header("Authorization", token)
                        .param("password", password).param("target_account", target.address()))
                .andExpect(status().isOk());
    }

    @Test
    void onlyConfirmationChangesWhereResetsGoAndCancelsOldLinks() throws Exception {
        var user = account();
        var token = token(user, "write");
        var old = user.username() + "@old.example";
        var next = user.username() + "@new.example";
        changeEmail(token, "wrong", old).andExpect(jsonPath("$.error").value("Incorrect password."));
        assertThat(mailer.sentTo(old)).isEmpty();
        changeEmail(token, PASSWORD, old).andExpect(jsonPath("$.status").value("success"));
        confirm(old).andExpect(status().isOk());
        changeEmail(token, PASSWORD, next).andExpect(jsonPath("$.status").value("success"));
        assertThat(accounts.emailsOf(List.of(user.id()))).containsEntry(user.id(), old);
        mvc.perform(post("/auth/password").param("email", old)).andExpect(status().isNoContent());
        resets.awaitSending();
        var reset = mailer.lastTokenSentTo(old);
        assertThat(resets.findAccount(reset)).isPresent();
        confirm(next).andExpect(status().isOk());
        assertThat(accounts.emailsOf(List.of(user.id()))).containsEntry(user.id(), next);
        assertThat(resets.findAccount(reset)).isEmpty();
        confirm(next).andExpect(status().isNotFound());
    }

    @Test
    void aFailedDeliveryReleasesTheAddressAndAnotherUserCannotTakeAReservedAddress() throws Exception {
        var user = account();
        var token = token(user, "write");
        var other = token(account(), "write");
        var email = user.username() + "@example.org";
        mailer.setFailing(true);
        try {
            mvc.perform(post("/api/pleroma/change_email").header("Authorization", token)
                            .param("password", PASSWORD).param("email", email))
                    .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.error").exists());
        } finally {
            mailer.setFailing(false);
        }
        changeEmail(other, PASSWORD, email).andExpect(jsonPath("$.status").value("success"));
        changeEmail(token, PASSWORD, email).andExpect(jsonPath("$.error").exists());
        confirm(email).andExpect(status().isOk());
        changeEmail(token, PASSWORD, email).andExpect(jsonPath("$.error").exists());
        assertThat(mailer.sentTo(email)).hasSize(1);
    }

    @Test
    void aNewRequestOrPasswordResetCancelsPendingEmailChanges() throws Exception {
        var user = account();
        var token = token(user, "write");
        var first = user.username() + "@first.example";
        var second = user.username() + "@second.example";
        changeEmail(token, PASSWORD, first).andExpect(jsonPath("$.status").value("success"));
        changeEmail(token, PASSWORD, second).andExpect(jsonPath("$.status").value("success"));
        confirm(first).andExpect(status().isNotFound());
        accounts.resetPassword(user.id(), "another password");
        confirm(second).andExpect(status().isNotFound());
        assertThat(accounts.emailsOf(List.of(user.id()))).isEmpty();
    }

    private ResultActions changeEmail(String token, String password, String email) throws Exception {
        return mvc.perform(post("/api/pleroma/change_email").header("Authorization", token)
                        .param("password", password).param("email", email))
                .andExpect(status().isOk());
    }

    private ResultActions confirm(String email) throws Exception {
        return mvc.perform(post("/signup/verify").with(csrf()).param("token", mailer.lastTokenSentTo(email)));
    }

    private Actor account() {
        var username = "u" + UUID.randomUUID().toString().replace("-", "").substring(0, 25);
        accounts.createAccount(username, PASSWORD).orElseThrow();
        return actors.findLocalByUsername(username).orElseThrow();
    }

    private String token(Actor user, String scope) throws Exception {
        return "Bearer " + TestOAuth.userToken(mvc, user.username(), PASSWORD, scope);
    }
}
