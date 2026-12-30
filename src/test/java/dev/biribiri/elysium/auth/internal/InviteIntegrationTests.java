package dev.biribiri.elysium.auth.internal;

import dev.biribiri.elysium.RecordingMailer;
import dev.biribiri.elysium.TestAccounts;
import dev.biribiri.elysium.TestOAuth;
import dev.biribiri.elysium.TestcontainersConfiguration;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.auth.Role;
import org.junit.jupiter.api.BeforeEach;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import picocli.CommandLine;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;

import static org.assertj.core.api.Assertions.assertThat;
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
 * Invites, with sign-ups closed, which is the default mode.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = "elysium.instance.base-url=https://elysium.example")
@AutoConfigureMockMvc
class InviteIntegrationTests {

    private static final String PASSWORD = "a long enough password";

    private final StringWriter out = new StringWriter();
    private final StringWriter err = new StringWriter();

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ActorService actors;

    @Autowired
    private LocalAccounts accounts;

    @Autowired
    private Invites invites;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private RecordingMailer mailer;

    @BeforeEach
    void makeSureAnAccountExists() {
        TestAccounts.makeSureAnAccountExists(actors);
    }

    @Test
    void appsCantSignUpWithoutAnInvite() throws Exception {
        mockMvc.perform(TestOAuth.signUpRequest(TestOAuth.appToken(mockMvc, "write"), "closedfromapp", PASSWORD))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("This action is not allowed"));
        assertThat(actors.findAnyLocalByUsername("closedfromapp")).isEmpty();
    }

    @Test
    void signUpsWithoutAnInviteAreClosed() throws Exception {
        mockMvc.perform(get("/signup")).andExpect(status().isNotFound());
        mockMvc.perform(get("/signup/verify").param("token", "anything")).andExpect(status().isNotFound());
        mockMvc.perform(post("/signup").with(csrf())
                        .param("username", "uninvited")
                        .param("password", PASSWORD)
                        .param("confirmPassword", PASSWORD))
                .andExpect(status().isNotFound());
        assertThat(actors.findAnyLocalByUsername("uninvited")).isEmpty();
        mockMvc.perform(get("/login")).andExpect(content().string(not(containsString("/signup"))));
        mockMvc.perform(get("/api/v1/instance"))
                .andExpect(jsonPath("$.registrations").value(false))
                .andExpect(jsonPath("$.approval_required").value(false));
        mockMvc.perform(get("/nodeinfo/2.1")).andExpect(jsonPath("$.openRegistrations").value(false));
    }

    @Test
    void anInviteMakesAnAccountWithoutAnEmailAddress() throws Exception {
        var invite = invites.create(null, null);
        assertThat(invite.url().toString()).isEqualTo("https://elysium.example/signup?invite=" + invite.code());

        mockMvc.perform(get("/signup").param("invite", invite.code()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("name=\"invite\"")))
                .andExpect(content().string(containsString("Email address (optional)")));
        signUp(invite.code(), "invited").andExpect(redirectedUrl("/login?registered"));

        var actor = actors.findLocalByUsername("invited").orElseThrow();
        assertThat(accounts.emailsOf(List.of(actor.id()))).isEmpty();
        assertThat(accounts.roleOf(actor.id()).id()).isEqualTo(Role.USER_ID);
        assertThat(invites.list().stream().filter(found -> found.id().equals(invite.id())).findFirst().orElseThrow().uses())
                .isOne();
    }

    @Test
    void anInvitedAccountKeepsItsAddressOnceConfirmed() throws Exception {
        var invite = invites.create(null, null);
        signUp(invite.code(), "invitedemail", "Invited.Email@mail.example")
                .andExpect(redirectedUrl("/login?registered&confirmEmail"));
        mockMvc.perform(get("/login").param("registered", "").param("confirmEmail", ""))
                .andExpect(content().string(containsString("emailed you a link")));

        var actor = actors.findLocalByUsername("invitedemail").orElseThrow();
        assertThat(accounts.emailsOf(List.of(actor.id()))).as("before confirming").isEmpty();
        var message = mailer.sentTo("invited.email@mail.example").getLast();
        assertThat(message.body()).contains("@invitedemail", "https://elysium.example/signup/verify?token=");
        var token = mailer.lastTokenSentTo("invited.email@mail.example");

        // Mail scanners open links, which mustn't confirm anything.
        mockMvc.perform(get("/signup/verify").param("token", token))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("@invitedemail")));
        assertThat(accounts.emailsOf(List.of(actor.id()))).as("after opening the link").isEmpty();

        mockMvc.perform(post("/signup/verify").with(csrf()).param("token", token))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("is confirmed")));
        assertThat(accounts.emailsOf(List.of(actor.id()))).containsEntry(actor.id(), "Invited.Email@mail.example");

        mockMvc.perform(post("/signup/verify").with(csrf()).param("token", token)).andExpect(status().isNotFound());
        assertThat(accounts.isEmailTaken("invited.email@mail.example")).isTrue();
    }

    @Test
    void anUnconfirmedAddressIsTakenUntilItsLinkExpires() throws Exception {
        var invite = invites.create(2, null);
        signUp(invite.code(), "holdsaddress", "held@mail.example")
                .andExpect(redirectedUrl("/login?registered&confirmEmail"));
        var token = mailer.lastTokenSentTo("held@mail.example");

        signUp(invite.code(), "wantsaddress", "HELD@mail.example")
                .andExpect(status().isUnprocessableContent())
                .andExpect(content().string(containsString("already in use")));
        assertThat(actors.findAnyLocalByUsername("wantsaddress")).isEmpty();
        assertThat(invites.isUsable(invite.code())).as("after a taken address").isTrue();

        jdbc.sql("UPDATE unconfirmed_email SET created_at = now() - interval '2 days' WHERE lower(email) = :email")
                .param("email", "held@mail.example")
                .update();
        mockMvc.perform(get("/signup/verify").param("token", token))
                .andExpect(status().isNotFound())
                .andExpect(content().string(not(containsString("/signup\""))));
        mockMvc.perform(post("/signup/verify").with(csrf()).param("token", token)).andExpect(status().isNotFound());
        signUp(invite.code(), "wantsaddress", "held@mail.example")
                .andExpect(redirectedUrl("/login?registered&confirmEmail"));
        var holder = actors.findLocalByUsername("holdsaddress").orElseThrow();
        assertThat(accounts.emailsOf(List.of(holder.id()))).isEmpty();
    }

    @Test
    void anInvalidAddressIsRefused() throws Exception {
        var invite = invites.create(null, null);
        signUp(invite.code(), "badaddress", "nowhere")
                .andExpect(status().isUnprocessableContent())
                .andExpect(content().string(containsString("valid email address")));
        assertThat(actors.findAnyLocalByUsername("badaddress")).isEmpty();
    }

    @Test
    void anAccountIsKeptWithoutItsAddressIfTheEmailFails() throws Exception {
        var invite = invites.create(null, null);
        mailer.setFailing(true);
        try {
            signUp(invite.code(), "unsentemail", "unsent@mail.example")
                    .andExpect(redirectedUrl("/login?registered&emailNotSent"));
        } finally {
            mailer.setFailing(false);
        }
        assertThat(actors.findLocalByUsername("unsentemail")).isPresent();
        assertThat(accounts.isEmailTaken("unsent@mail.example")).isFalse();
    }

    @Test
    void appsCanGiveAnInvitedAddress() throws Exception {
        var token = TestOAuth.appToken(mockMvc, "write");
        var invite = invites.create(null, null);
        mockMvc.perform(TestOAuth.signUpRequest(token, "appinvited", "appinvited@mail.example", PASSWORD)
                        .param("invite_code", invite.code()))
                .andExpect(status().isOk());
        assertThat(mailer.sentTo("appinvited@mail.example")).hasSize(1);

        mockMvc.perform(TestOAuth.signUpRequest(token, "appinvitedtoo", "appinvited@mail.example", PASSWORD)
                        .param("invite_code", invite.code()))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.details.email[0].error").value("ERR_TAKEN"));
        mockMvc.perform(TestOAuth.signUpRequest(token, "appinvitedbad", "nowhere", PASSWORD)
                        .param("invite_code", invite.code()))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.details.email[0].error").value("ERR_INVALID"));
        assertThat(actors.findAnyLocalByUsername("appinvitedtoo")).isEmpty();
        assertThat(actors.findAnyLocalByUsername("appinvitedbad")).isEmpty();
    }

    @Test
    void anInviteCanBeUsedUpButNotByASignUpThatFails() throws Exception {
        var invite = invites.create(1, null);
        assertThat(accounts.signUp("alreadyhere", PASSWORD)).isTrue();

        signUp(invite.code(), "alreadyhere").andExpect(status().isUnprocessableContent());
        assertThat(invites.isUsable(invite.code())).as("after a taken username").isTrue();

        signUp(invite.code(), "usedonce").andExpect(redirectedUrl("/login?registered"));
        signUp(invite.code(), "usedtwice")
                .andExpect(status().isNotFound())
                .andExpect(content().string(containsString("used up")));
        mockMvc.perform(get("/signup").param("invite", invite.code())).andExpect(status().isNotFound());

        assertThat(actors.findAnyLocalByUsername("usedtwice")).isEmpty();
    }

    @Test
    void anExpiredOrRevokedInviteDoesntWork() throws Exception {
        var expired = invites.create(null, Instant.now().minusSeconds(1));
        var revoked = invites.create(null, null);
        assertThat(invites.revoke(revoked.id())).isTrue();
        assertThat(invites.revoke(revoked.id())).isFalse();

        signUp(expired.code(), "expiredinvite").andExpect(status().isNotFound());
        signUp(revoked.code(), "revokedinvite").andExpect(status().isNotFound());
        signUp("not-an-invite", "noinvite").andExpect(status().isNotFound());

        assertThat(actors.findAnyLocalByUsername("expiredinvite")).isEmpty();
        assertThat(actors.findAnyLocalByUsername("revokedinvite")).isEmpty();
    }

    @Test
    void onlyAHashIsStored() {
        var invite = invites.create(null, null);

        var stored = jdbc.sql("SELECT code_hash FROM invite WHERE id = :id")
                .param("id", invite.id())
                .query(String.class)
                .single();
        assertThat(stored).isNotEqualTo(invite.code()).isEqualTo(SecretCodes.hash(invite.code()));
    }

    @Test
    void commandsCreateListAndRevoke() {
        assertThat(run(createInvite(), "--max-uses", "2", "--expires-in", "7d")).isZero();
        var printed = out.toString().lines().toList();
        assertThat(printed.get(1)).startsWith("https://elysium.example/signup?invite=");
        var id = printed.get(0).replace("Created invite ", "");
        assertThat(invites.isUsable(printed.get(1).substring(printed.get(1).indexOf('=') + 1))).isTrue();

        var list = new ListInvitesCommand();
        list.wire(invites);
        assertThat(run(list)).isZero();
        assertThat(out.toString()).contains(id + "  created ", "0 of 2 uses", "expires ");

        var revoke = new RevokeInviteCommand();
        revoke.wire(invites);
        assertThat(run(revoke, id)).isZero();
        assertThat(run(revoke, id)).isOne();
        assertThat(run(list)).isZero();
        assertThat(out.toString()).contains("revoked");

        assertThat(run(createInvite(), "--max-uses", "0")).isOne();
        assertThat(run(createInvite(), "--expires-in", "soon")).isOne();
        assertThat(err.toString()).contains("--max-uses", "--expires-in");
    }

    @Test
    void anAdminCanCreateAndRevokeAnInviteFromTheAdminPage() throws Exception {
        var admin = adminSession();

        var page = mockMvc.perform(post("/admin/invites").session(admin).with(csrf())
                        .param("max_uses", "3")
                        .param("expires_in", "7 days"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("can't be shown again")))
                .andReturn().getResponse().getContentAsString();
        var code = page.replaceAll("(?s).*https://elysium\\.example/signup\\?invite=([^<\"&]+).*", "$1");
        assertThat(invites.isUsable(code)).isTrue();
        var created = invites.list().getFirst();
        assertThat(created.maxUses()).isEqualTo(3);
        assertThat(created.expiresAt()).isBetween(Instant.now().plusSeconds(6 * 86400), Instant.now().plusSeconds(7 * 86400));

        mockMvc.perform(get("/admin/invites").session(admin))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("0 of 3 uses")))
                .andExpect(content().string(not(containsString(code))));

        mockMvc.perform(post("/admin/invites/" + created.id() + "/revoke").session(admin).with(csrf()))
                .andExpect(redirectedUrl("/admin/invites"));
        assertThat(invites.isUsable(code)).as("after revoking").isFalse();

        mockMvc.perform(post("/admin/invites/" + created.id() + "/revoke").session(admin).with(csrf()))
                .andExpect(redirectedUrl("/admin/invites"));
        mockMvc.perform(post("/admin/invites/not-an-id/revoke").session(admin).with(csrf()))
                .andExpect(redirectedUrl("/admin/invites"));
        mockMvc.perform(get("/admin/invites").session(admin))
                .andExpect(content().string(containsString("Revoked")))
                .andExpect(content().string(not(containsString("/admin/invites/" + created.id() + "/revoke"))));
    }

    @Test
    void theAdminPageRefusesBadInvites() throws Exception {
        var admin = adminSession();
        var before = invites.list().size();

        for (var maxUses : List.of("0", "-1", "lots")) {
            mockMvc.perform(post("/admin/invites").session(admin).with(csrf()).param("max_uses", maxUses))
                    .andExpect(status().isUnprocessableContent())
                    .andExpect(content().string(containsString("at least 1")));
        }
        mockMvc.perform(post("/admin/invites").session(admin).with(csrf()).param("expires_in", "a century"))
                .andExpect(status().isUnprocessableContent());

        assertThat(invites.list()).hasSize(before);
    }

    @Test
    void onlyAdminsCanManageInvites() throws Exception {
        var username = "notadmin" + UUID.randomUUID().toString().substring(0, 8);
        assertThat(accounts.signUp(username, PASSWORD)).isTrue();
        var session = TestOAuth.logIn(mockMvc, username, PASSWORD);
        var invite = invites.create(null, null);

        mockMvc.perform(get("/admin/invites").session(session)).andExpect(status().isForbidden());
        mockMvc.perform(post("/admin/invites").session(session).with(csrf())).andExpect(status().isForbidden());
        mockMvc.perform(post("/admin/invites/" + invite.id() + "/revoke").session(session).with(csrf()))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/admin/invites").session(adminSession())).andExpect(status().isForbidden());

        assertThat(invites.isUsable(invite.code())).isTrue();
    }

    private MockHttpSession adminSession() throws Exception {
        var username = "admin" + UUID.randomUUID().toString().substring(0, 8);
        assertThat(accounts.signUp(username, PASSWORD)).isTrue();
        accounts.setRole(actors.findLocalByUsername(username).orElseThrow().id(), Role.ADMIN_ID);
        return TestOAuth.logIn(mockMvc, username, PASSWORD);
    }

    private ResultActions signUp(String invite, String username) throws Exception {
        return signUp(invite, username, null);
    }

    private ResultActions signUp(String invite, String username, @Nullable String email) throws Exception {
        var request = post("/signup").with(csrf())
                .param("invite", invite)
                .param("username", username)
                .param("password", PASSWORD)
                .param("confirmPassword", PASSWORD);
        return mockMvc.perform(email == null ? request : request.param("email", email));
    }

    private CreateInviteCommand createInvite() {
        var command = new CreateInviteCommand();
        command.wire(invites);
        return command;
    }

    private int run(Callable<Integer> command, String... args) {
        return new CommandLine(command)
                .setOut(new PrintWriter(out, true))
                .setErr(new PrintWriter(err, true))
                .execute(args);
    }
}
