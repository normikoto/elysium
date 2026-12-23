package dev.biribiri.elysium.auth.internal;

import com.jayway.jsonpath.JsonPath;
import dev.biribiri.elysium.RecordingMailServers;
import dev.biribiri.elysium.RecordingMailer;
import dev.biribiri.elysium.TestAccounts;
import dev.biribiri.elysium.TestOAuth;
import dev.biribiri.elysium.TestcontainersConfiguration;
import dev.biribiri.elysium.actor.ActorDataRemoval;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.moderation.CanonicalEmailBlocks;
import dev.biribiri.elysium.moderation.EmailDomainBlocks;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * What blocks on email domains and addresses do to sign-ups and address changes, and what suspending does to an address.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = {
        "elysium.instance.base-url=https://emailsignups.example",
        "elysium.registration.mode=open"
})
@AutoConfigureMockMvc
class EmailBlockSignUpIntegrationTests {

    private static final String PASSWORD = "a long enough password";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ActorService actors;
    @Autowired
    private LocalAccounts accounts;
    @Autowired
    private AccountModeration moderation;
    @Autowired
    private SignUps signUps;
    @Autowired
    private EmailDomainBlocks domains;
    @Autowired
    private CanonicalEmailBlocks addresses;
    @Autowired
    private RecordingMailer mailer;
    @Autowired
    private RecordingMailServers mailServers;
    @Autowired
    private List<ActorDataRemoval> removals;
    @Autowired
    private JdbcClient jdbc;

    @BeforeEach
    void makeSureAnAccountExists() {
        TestAccounts.makeSureAnAccountExists(actors);
    }

    @AfterEach
    void removeBlocks() {
        mailServers.setFailing(false);
        jdbc.sql("DELETE FROM email_domain_block").update();
        jdbc.sql("DELETE FROM canonical_email_block").update();
    }

    @Test
    void aBlockedProviderIsRefused() throws Exception {
        domains.create("blocked.example", false);
        mailServers.set("throwaway.example", "mx.blocked.example.");

        signUp("ebpage", "ebpage@sub.blocked.example", null)
                .andExpect(status().isUnprocessableContent())
                .andExpect(content().string(containsString("sign up with that email provider")));
        appSignUp("ebapp", "ebapp@throwaway.example")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error").value("Validation failed: Email uses a disallowed e-mail provider"))
                .andExpect(jsonPath("$.details.email[0].error").value("ERR_BLOCKED"));
        signUp("ebfine", "ebfine@fine.example", null).andExpect(status().isOk());

        assertThat(accounts.isUsernamePending("ebpage")).isFalse();
        assertThat(accounts.isUsernamePending("ebapp")).isFalse();
        assertThat(mailer.sentTo("ebpage@sub.blocked.example")).isEmpty();
    }

    @Test
    void aBlockedAddressLooksTaken() throws Exception {
        addresses.create("spammer@mail.example");

        signUp("ebtaken", "Spam.mer+2@mail.example", null)
                .andExpect(status().isUnprocessableContent())
                .andExpect(content().string(containsString("That email address is already in use.")));
        appSignUp("ebtaken", "spammer+3@mail.example")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.details.email[0].error").value("ERR_TAKEN"));
    }

    @Test
    void signUpsCanWaitForApprovalInstead() throws Exception {
        domains.create("approve.example", true);

        signUp("ebwaits", "ebwaits@approve.example", null).andExpect(status().isOk());
        assertThat(mailer.sentTo("ebwaits@approve.example").getLast().body()).contains("an admin has to approve");
        confirm("ebwaits@approve.example").andExpect(status().isOk());

        assertThat(actors.findAnyLocalByUsername("ebwaits")).isEmpty();
        assertThat(signUps.findAwaitingApproval("ebwaits")).isPresent();
    }

    @Test
    void anInviteSkipsBlocks() throws Exception {
        domains.create("blocked.example", false);
        addresses.create("ebinvited@blocked.example");

        signUp("ebinvited", "ebinvited@blocked.example", TestAccounts.invite(jdbc))
                .andExpect(redirectedUrl("/login?registered&confirmEmail"));
        confirm("ebinvited@blocked.example").andExpect(status().isOk());

        var id = actors.findLocalByUsername("ebinvited").orElseThrow().id();
        assertThat(accounts.emailsOf(List.of(id))).containsEntry(id, "ebinvited@blocked.example");
    }

    @Test
    void nobodyIsLetThroughWhileDnsDoesntAnswer() throws Exception {
        domains.create("blocked.example", false);
        mailServers.setFailing(true);

        signUp("ebdns", "ebdns@slow.example", null)
                .andExpect(status().isServiceUnavailable())
                .andExpect(content().string(containsString("check your email address. Try again later.")));
        appSignUp("ebdns", "ebdns@slow.example")
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error").isString());
        assertThat(accounts.isUsernamePending("ebdns")).isFalse();
    }

    @Test
    void aCorrectedAddressIsCheckedToo() throws Exception {
        var response = appSignUp("ebresend", "ebresend@fine.example").andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String token = JsonPath.read(response, "$.access_token");
        domains.create("blocked.example", false);
        domains.create("approve.example", true);
        addresses.create("spammer@mail.example");

        resend(token, "ebresend@blocked.example")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.details.email[0].error").value("ERR_BLOCKED"));
        resend(token, "spammer@mail.example")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.details.email[0].error").value("ERR_TAKEN"));
        mailServers.setFailing(true);
        resend(token, "ebresend@slow.example").andExpect(status().isServiceUnavailable());
        mailServers.setFailing(false);

        resend(token, "ebresend@approve.example").andExpect(status().isOk());
        assertThat(mailer.sentTo("ebresend@approve.example").getLast().body()).contains("an admin has to approve");
        confirm("ebresend@approve.example").andExpect(status().isOk());
        assertThat(signUps.findAwaitingApproval("ebresend")).isPresent();
    }

    @Test
    void aBlockStopsSignUpsWaitingToBeConfirmed() throws Exception {
        signUp("ebprovider", "ebprovider@later.example", null).andExpect(status().isOk());
        signUp("ebaddress", "ebaddress+1@mail.example", null).andExpect(status().isOk());
        var domain = domains.create("later.example", false);
        addresses.create("ebaddress@mail.example");

        for (var email : List.of("ebprovider@later.example", "ebaddress+1@mail.example")) {
            confirm(email).andExpect(status().isForbidden())
                    .andExpect(content().string(containsString("sign up with this email address")));
        }
        assertThat(actors.findAnyLocalByUsername("ebprovider")).isEmpty();
        assertThat(actors.findAnyLocalByUsername("ebaddress")).isEmpty();

        domains.delete(domain.id());
        confirm("ebprovider@later.example").andExpect(redirectedUrl("/login?registered"));
    }

    @Test
    void aBlockCanMakeAWaitingSignUpNeedApproval() throws Exception {
        signUp("ebapprovelater", "ebapprovelater@approve.example", null).andExpect(status().isOk());
        domains.create("approve.example", true);

        confirm("ebapprovelater@approve.example").andExpect(status().isOk());

        assertThat(actors.findAnyLocalByUsername("ebapprovelater")).isEmpty();
        assertThat(signUps.findAwaitingApproval("ebapprovelater").orElseThrow().requiresApproval()).isTrue();
    }

    @Test
    void aLinkStillWorksAfterDnsDidntAnswer() throws Exception {
        signUp("ebretry", "ebretry@slow.example", null).andExpect(status().isOk());
        domains.create("blocked.example", false);
        mailServers.setFailing(true);

        confirm("ebretry@slow.example").andExpect(status().isServiceUnavailable())
                .andExpect(content().string(containsString("check your email address. Try again later.")))
                .andExpect(content().string(containsString("name=\"token\"")));
        assertThat(actors.findAnyLocalByUsername("ebretry")).isEmpty();

        mailServers.setFailing(false);
        confirm("ebretry@slow.example").andExpect(redirectedUrl("/login?registered"));
    }

    @Test
    void anAccountCantSwitchToABlockedAddress() throws Exception {
        accounts.createAccount("ebswitch", PASSWORD).orElseThrow();
        var token = TestOAuth.userToken(mockMvc, "ebswitch", PASSWORD, "write");
        domains.create("blocked.example", false);
        domains.create("approve.example", true);
        addresses.create("spammer@mail.example");

        changeEmail(token, "ebswitch@blocked.example")
                .andExpect(jsonPath("$.error").value(containsString("email provider")));
        changeEmail(token, "s.pammer@mail.example")
                .andExpect(jsonPath("$.error").value(containsString("already taken")));
        mailServers.setFailing(true);
        changeEmail(token, "ebswitch@slow.example").andExpect(status().isServiceUnavailable());
        mailServers.setFailing(false);
        changeEmail(token, "ebswitch@approve.example").andExpect(jsonPath("$.status").value("success"));
    }

    @Test
    void suspendingAnAccountBlocksItsAddressUntilItEnds() throws Exception {
        var id = account("ebsuspend", "ebsuspend@mail.example");

        moderation.suspend(id, Optional.empty());
        assertThat(addresses.matching("ebsuspend@mail.example").orElseThrow().accountId()).isEqualTo(id);
        signUp("ebagain", "eb.suspend+2@mail.example", null).andExpect(status().isUnprocessableContent());

        moderation.unsuspend(id, Optional.empty());
        assertThat(addresses.matching("ebsuspend@mail.example")).isEmpty();
        signUp("ebagain", "eb.suspend+2@mail.example", null).andExpect(status().isOk());
    }

    @Test
    void endingASuspensionKeepsTheBlockForAnotherSuspendedAccount() throws Exception {
        var first = account("ebfirst", "ebshared@mail.example");
        var second = account("ebsecond", "ebshared+2@mail.example");
        moderation.suspend(first, Optional.empty());
        moderation.suspend(second, Optional.empty());

        moderation.unsuspend(first, Optional.empty());
        assertThat(addresses.matching("ebshared@mail.example").orElseThrow().accountId()).isEqualTo(second);

        moderation.unsuspend(second, Optional.empty());
        assertThat(addresses.matching("ebshared@mail.example")).isEmpty();
    }

    @Test
    void anAddressConfirmedDuringASuspensionIsBlocked() throws Exception {
        signUp("eblate", "eblate@mail.example", TestAccounts.invite(jdbc)).andExpect(status().is3xxRedirection());
        var id = actors.findLocalByUsername("eblate").orElseThrow().id();
        moderation.suspend(id, Optional.empty());
        assertThat(addresses.matching("eblate@mail.example")).isEmpty();

        confirm("eblate@mail.example").andExpect(status().isOk());
        assertThat(addresses.matching("eblate@mail.example").orElseThrow().accountId()).isEqualTo(id);

        moderation.unsuspend(id, Optional.empty());
        assertThat(addresses.matching("eblate@mail.example")).isEmpty();
    }

    @Test
    void endingASuspensionKeepsABlockAnAdminMade() throws Exception {
        var id = account("ebmanual", "ebmanual@mail.example");
        var block = addresses.create("ebmanual@mail.example");

        moderation.suspend(id, Optional.empty());
        moderation.unsuspend(id, Optional.empty());

        assertThat(addresses.matching("ebmanual@mail.example")).contains(block);
    }

    @Test
    void aDeletedAccountsBlockStaysWithoutTheAccount() throws Exception {
        var id = account("ebdeleted", "ebdeleted@mail.example");
        moderation.suspend(id, Optional.empty());

        moderation.delete(id, Optional.empty());
        removals.forEach(removal -> removal.removeForDeleted(id));

        assertThat(addresses.matching("ebdeleted@mail.example").orElseThrow().accountId()).isNull();
    }

    @Test
    void aDeletedAccountsBlockStaysWhenAnotherAccountHasIt() throws Exception {
        var first = account("ebkept", "ebkept@mail.example");
        var second = account("ebgone", "ebkept+2@mail.example");
        moderation.suspend(first, Optional.empty());
        moderation.suspend(second, Optional.empty());

        moderation.delete(second, Optional.empty());
        moderation.unsuspend(first, Optional.empty());

        assertThat(addresses.matching("ebkept@mail.example")).isPresent();
    }

    private UUID account(String username, String email) throws Exception {
        signUp(username, email, null).andExpect(status().isOk());
        confirm(email).andExpect(redirectedUrl("/login?registered"));
        return actors.findLocalByUsername(username).orElseThrow().id();
    }

    private ResultActions signUp(String username, String email, @Nullable String invite) throws Exception {
        var request = post("/signup").with(csrf())
                .param("username", username)
                .param("password", PASSWORD)
                .param("confirmPassword", PASSWORD)
                .param("email", email);
        return mockMvc.perform(invite == null ? request : request.param("invite", invite));
    }

    private ResultActions appSignUp(String username, String email) throws Exception {
        return mockMvc.perform(
                TestOAuth.signUpRequest(TestOAuth.appToken(mockMvc, "read write"), username, email, PASSWORD));
    }

    private ResultActions resend(String token, String email) throws Exception {
        return mockMvc.perform(post("/api/v1/emails/confirmations")
                .header("Authorization", "Bearer " + token).param("email", email));
    }

    private ResultActions changeEmail(String token, String email) throws Exception {
        return mockMvc.perform(post("/api/pleroma/change_email")
                .header("Authorization", "Bearer " + token).param("password", PASSWORD).param("email", email));
    }

    private ResultActions confirm(String email) throws Exception {
        return mockMvc.perform(post("/signup/verify").with(csrf()).param("token", mailer.lastTokenSentTo(email)));
    }
}
