package dev.biribiri.elysium.auth.internal;

import com.jayway.jsonpath.JsonPath;
import dev.biribiri.elysium.RecordingMailer;
import dev.biribiri.elysium.TestAccounts;
import dev.biribiri.elysium.TestOAuth;
import dev.biribiri.elysium.TestcontainersConfiguration;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.auth.Role;
import dev.biribiri.elysium.moderation.IpBlock.Severity;
import dev.biribiri.elysium.moderation.IpBlocks;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import picocli.CommandLine;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * What IP blocks do to sign-ups, with and without an invite.
 */
class IpBlockSignUpIntegrationTests {

    private static final String PASSWORD = "a long enough password";
    private static final String BLOCKED = "203.0.113.5";
    private static final String OTHER = "198.51.100.5";

    /**
     * Sign-ups are closed by default, so everyone here has an invite.
     */
    @Nested
    @Import(TestcontainersConfiguration.class)
    @SpringBootTest(properties = "elysium.instance.base-url=https://elysium.example")
    @AutoConfigureMockMvc
    class WithAnInvite extends Fixture {

        @Test
        void aSignUpBlockStopsThem() throws Exception {
            block(Severity.SIGN_UP_BLOCK);
            var invite = invites.create(1, null);

            from(BLOCKED, get("/signup").param("invite", invite.code()))
                    .andExpect(status().isForbidden())
                    .andExpect(content().string(containsString("accepting sign-ups from your network")));
            signUp(BLOCKED, invite.code(), "ipstopped", null).andExpect(status().isForbidden());
            from(BLOCKED, TestOAuth.signUpRequest(TestOAuth.appToken(mockMvc, "write"), "ipstopped", null, PASSWORD)
                    .param("invite_code", invite.code()))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.error").value("This action is not allowed"));

            assertThat(actors.findAnyLocalByUsername("ipstopped")).isEmpty();
            assertThat(invites.isUsable(invite.code())).isTrue();
            signUp(OTHER, invite.code(), "ipelsewhere", null).andExpect(redirectedUrl("/login?registered"));
        }

        @Test
        void withoutAnAddressTheyWaitForAnAdminStraightAway() throws Exception {
            block(Severity.SIGN_UP_REQUIRES_APPROVAL);
            var invite = invites.create(1, null);

            from(BLOCKED, get("/signup").param("invite", invite.code()))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("name=\"reason\"")))
                    .andExpect(content().string(containsString("An admin has to approve your account")));
            from(OTHER, get("/signup").param("invite", invite.code()))
                    .andExpect(content().string(not(containsString("name=\"reason\""))));
            signUp(BLOCKED, invite.code(), "ipnoaddress", null)
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("try logging in later")));

            assertThat(actors.findAnyLocalByUsername("ipnoaddress")).isEmpty();
            assertThat(invites.isUsable(invite.code())).isFalse();
            var pending = signUps.findAwaitingApproval("ipnoaddress").orElseThrow();
            assertThat(pending.email()).isNull();
            assertThat(pending.reason()).isEqualTo("Because");

            var admin = admin();
            mockMvc.perform(get("/admin/sign-ups").session(TestOAuth.logIn(mockMvc, admin, PASSWORD)))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("ipnoaddress")))
                    .andExpect(content().string(containsString("No email address")));
            var token = TestOAuth.userToken(mockMvc, admin, PASSWORD, "admin:read:accounts");
            mockMvc.perform(get("/api/v1/admin/accounts/" + pending.id()).header("Authorization", "Bearer " + token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.approved").value(false))
                    .andExpect(jsonPath("$.email").isEmpty());
            mockMvc.perform(get("/api/v1/admin/accounts").param("pending", "true")
                            .header("Authorization", "Bearer " + token))
                    .andExpect(jsonPath("$[*].username").value(hasItem("ipnoaddress")));
            assertThat(listSignUps()).contains("ipnoaddress  no email address");

            assertThat(signUps.approve(pending.id())).isTrue();
            assertThat(actors.findLocalByUsername("ipnoaddress")).isPresent();
            assertThat(accounts.emailsOf(List.of(pending.id()))).isEmpty();
        }

        @Test
        void theyCanBeRejectedWithoutAnAddress() throws Exception {
            block(Severity.SIGN_UP_REQUIRES_APPROVAL);
            signUp(BLOCKED, invites.create(null, null).code(), "iprejected", null).andExpect(status().isOk());

            assertThat(signUps.reject(signUps.findAwaitingApproval("iprejected").orElseThrow().id())).isTrue();

            assertThat(signUps.findAwaitingApproval("iprejected")).isEmpty();
        }

        @Test
        void withAnAddressTheyConfirmItFirstEvenWhileSignUpsAreClosed() throws Exception {
            var block = block(Severity.SIGN_UP_REQUIRES_APPROVAL);
            signUp(BLOCKED, invites.create(null, null).code(), "ipaddress", "ipaddress@mail.example")
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("ipaddress@mail.example")));
            assertThat(signUps.findAwaitingApproval("ipaddress")).isEmpty();
            assertThat(mailer.sentTo("ipaddress@mail.example").getLast().body()).contains("an admin has to approve");

            // They still need approval once the block is gone, or from another address.
            blocks.delete(block);
            var token = mailer.lastTokenSentTo("ipaddress@mail.example");
            from(OTHER, get("/signup/verify").param("token", token))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("admin has to approve")));
            from(OTHER, post("/signup/verify").with(csrf()).param("token", token))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("Thanks for confirming your address")));

            var pending = signUps.findAwaitingApproval("ipaddress").orElseThrow();
            assertThat(signUps.approve(pending.id())).isTrue();
            assertThat(accounts.emailsOf(List.of(pending.id()))).containsEntry(pending.id(), "ipaddress@mail.example");
            assertThat(mailer.sentTo("ipaddress@mail.example").getLast().body()).contains("has been approved");
        }

        @Test
        void theyWaitWithoutTheAddressIfItsEmailCantBeSent() throws Exception {
            block(Severity.SIGN_UP_REQUIRES_APPROVAL);
            mailer.setFailing(true);
            try {
                signUp(BLOCKED, invites.create(1, null).code(), "ipnotsent", "ipnotsent@mail.example")
                        .andExpect(status().isOk())
                        .andExpect(content().string(containsString("send the email to confirm your address")));
            } finally {
                mailer.setFailing(false);
            }

            assertThat(signUps.findAwaitingApproval("ipnotsent").orElseThrow().email()).isNull();
            assertThat(accounts.isEmailTaken("ipnotsent@mail.example")).isFalse();
        }

        @Test
        void aRefusedSignUpDoesntUseTheInvite() throws Exception {
            block(Severity.SIGN_UP_REQUIRES_APPROVAL);
            var invite = invites.create(1, null);
            assertThat(accounts.signUp("iptaken", PASSWORD)).isTrue();

            signUp(BLOCKED, invite.code(), "iptaken", null)
                    .andExpect(status().isUnprocessableContent())
                    .andExpect(content().string(containsString("That username is taken")));
            assertThat(invites.isUsable(invite.code())).isTrue();

            signUp(BLOCKED, "no-such-invite", "ipnoinvite", null).andExpect(status().isNotFound());
            assertThat(accounts.isUsernamePending("ipnoinvite")).isFalse();
        }

        @Test
        void anAppsTokenWorksOnceTheyAreApproved() throws Exception {
            block(Severity.SIGN_UP_REQUIRES_APPROVAL);
            var response = from(BLOCKED, TestOAuth.signUpRequest(
                            TestOAuth.appToken(mockMvc, "read write"), "ipfromapp", null, PASSWORD)
                    .param("invite_code", invites.create(1, null).code())
                    .param("reason", "From an app"))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            String token = JsonPath.read(response, "$.access_token");

            verifyCredentials(token)
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.error").value("Your login is currently pending approval"));
            var pending = signUps.findAwaitingApproval("ipfromapp").orElseThrow();
            assertThat(pending.reason()).isEqualTo("From an app");
            assertThat(signUps.approve(pending.id())).isTrue();
            verifyCredentials(token).andExpect(status().isOk());
        }

        private String listSignUps() {
            var out = new StringWriter();
            var command = new ListSignUpsCommand();
            command.wire(signUps);
            assertThat(new CommandLine(command).setOut(new PrintWriter(out, true)).execute()).isZero();
            return out.toString();
        }
    }

    @Nested
    @Import(TestcontainersConfiguration.class)
    @SpringBootTest(properties = {
            "elysium.instance.base-url=https://opensignups.example",
            "elysium.registration.mode=open"
    })
    @AutoConfigureMockMvc
    class WithoutAnInvite extends Fixture {

        @Test
        void aSignUpBlockStopsThem() throws Exception {
            block(Severity.SIGN_UP_BLOCK);

            from(BLOCKED, get("/signup")).andExpect(status().isForbidden());
            signUp(BLOCKED, null, "openstopped", "openstopped@mail.example").andExpect(status().isForbidden());
            from(BLOCKED, TestOAuth.signUpRequest(TestOAuth.appToken(mockMvc, "write"), "openstopped", PASSWORD))
                    .andExpect(status().isForbidden());

            assertThat(accounts.isUsernamePending("openstopped")).isFalse();
            assertThat(mailer.sentTo("openstopped@mail.example")).isEmpty();
        }

        @Test
        void theyWaitForAnAdminAfterConfirming() throws Exception {
            block(Severity.SIGN_UP_REQUIRES_APPROVAL);
            from(BLOCKED, get("/signup")).andExpect(content().string(containsString("name=\"reason\"")));
            from(OTHER, get("/signup")).andExpect(content().string(not(containsString("name=\"reason\""))));

            signUp(BLOCKED, null, "openwaits", "openwaits@mail.example").andExpect(status().isOk());
            confirm("openwaits").andExpect(status().isOk())
                    .andExpect(content().string(containsString("admin has to approve")));
            signUp(OTHER, null, "opendoesnt", "opendoesnt@mail.example").andExpect(status().isOk());
            confirm("opendoesnt").andExpect(redirectedUrl("/login?registered"));

            assertThat(actors.findAnyLocalByUsername("openwaits")).isEmpty();
            assertThat(signUps.findAwaitingApproval("openwaits")).isPresent();
            assertThat(actors.findLocalByUsername("opendoesnt")).isPresent();
        }

        @Test
        void appSignUpsWaitForAnAdminTooAndAResentEmailSaysSo() throws Exception {
            block(Severity.SIGN_UP_REQUIRES_APPROVAL);
            var response = from(BLOCKED,
                    TestOAuth.signUpRequest(TestOAuth.appToken(mockMvc, "read write"), "openapp", PASSWORD))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            String token = JsonPath.read(response, "$.access_token");
            mockMvc.perform(post("/api/v1/emails/confirmations").header("Authorization", "Bearer " + token))
                    .andExpect(status().isOk());

            assertThat(mailer.sentTo("openapp@mail.example")).hasSize(2)
                    .allSatisfy(message -> assertThat(message.body()).contains("an admin has to approve"));
            confirm("openapp").andExpect(status().isOk());
            verifyCredentials(token)
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.error").value("Your login is currently pending approval"));
        }

        private ResultActions confirm(String username) throws Exception {
            return from(OTHER, post("/signup/verify").with(csrf())
                    .param("token", mailer.lastTokenSentTo(username + "@mail.example")));
        }
    }

    abstract static class Fixture {

        @Autowired
        MockMvc mockMvc;
        @Autowired
        ActorService actors;
        @Autowired
        LocalAccounts accounts;
        @Autowired
        SignUps signUps;
        @Autowired
        Invites invites;
        @Autowired
        IpBlocks blocks;
        @Autowired
        RecordingMailer mailer;
        @Autowired
        JdbcClient jdbc;

        @BeforeEach
        void makeSureAnAccountExists() {
            TestAccounts.makeSureAnAccountExists(actors);
        }

        @AfterEach
        void removeBlocks() {
            blocks.all().forEach(block -> blocks.delete(block.id()));
        }

        UUID block(Severity severity) {
            return blocks.create("203.0.113.0/24", severity, null, null, OTHER).id();
        }

        ResultActions signUp(String address, @Nullable String invite, String username, @Nullable String email)
                throws Exception {
            var request = post("/signup").with(csrf())
                    .param("username", username)
                    .param("password", PASSWORD)
                    .param("confirmPassword", PASSWORD)
                    .param("reason", "Because");
            if (invite != null) {
                request.param("invite", invite);
            }
            if (email != null) {
                request.param("email", email);
            }
            return from(address, request);
        }

        ResultActions from(String address, MockHttpServletRequestBuilder request) throws Exception {
            return mockMvc.perform(request.with(sent -> {
                sent.setRemoteAddr(address);
                return sent;
            }));
        }

        ResultActions verifyCredentials(String token) throws Exception {
            return mockMvc.perform(
                    get("/api/v1/accounts/verify_credentials").header("Authorization", "Bearer " + token));
        }

        String admin() {
            var username = "admin" + UUID.randomUUID().toString().substring(0, 8);
            assertThat(accounts.signUp(username, PASSWORD)).isTrue();
            accounts.setRole(actors.findLocalByUsername(username).orElseThrow().id(), Role.ADMIN_ID);
            return username;
        }
    }
}
