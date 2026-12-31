package dev.biribiri.elysium.auth.internal;

import com.jayway.jsonpath.JsonPath;
import dev.biribiri.elysium.RecordingMailer;
import dev.biribiri.elysium.TestAccounts;
import dev.biribiri.elysium.TestOAuth;
import dev.biribiri.elysium.TestcontainersConfiguration;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.auth.Role;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import picocli.CommandLine;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.UUID;
import java.util.concurrent.Callable;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Sign-ups in the approval mode, which wait for an admin once they've confirmed their address.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = {
        "elysium.instance.base-url=https://approvals.example",
        "elysium.registration.mode=approval"
})
@AutoConfigureMockMvc
class SignUpApprovalIntegrationTests {

    private static final String PASSWORD = "a long enough password";
    private static final String ADMIN_ACCOUNTS = "/api/v1/admin/accounts";
    private static final String ADMIN_ACCOUNTS_V2 = "/api/v2/admin/accounts";

    private final StringWriter out = new StringWriter();
    private final StringWriter err = new StringWriter();

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ActorService actors;

    @Autowired
    private LocalAccounts accounts;

    @Autowired
    private SignUps signUps;

    @Autowired
    private RecordingMailer mailer;

    @Autowired
    private JdbcClient jdbc;

    @BeforeEach
    void makeSureAnAccountExists() {
        TestAccounts.makeSureAnAccountExists(actors);
    }

    @Test
    void theFormAsksWhyTheyWantToJoin() throws Exception {
        mockMvc.perform(get("/signup"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("name=\"reason\"")));
    }

    @Test
    void theServerSaysThatApprovalIsNeeded() throws Exception {
        mockMvc.perform(get("/api/v1/instance"))
                .andExpect(jsonPath("$.registrations").value(true))
                .andExpect(jsonPath("$.approval_required").value(true))
                .andExpect(jsonPath("$.invites_enabled").value(false));
        mockMvc.perform(get("/nodeinfo/2.1")).andExpect(jsonPath("$.openRegistrations").value(true));
    }

    @Test
    void anUnconfirmedSignUpIsntListed() throws Exception {
        signUp("unconfirmed", "").andExpect(status().isOk());

        assertThat(signUps.findAwaitingApproval("unconfirmed")).isEmpty();
        assertThat(signUps.approve(pendingId("unconfirmed"))).isFalse();
        assertThat(actors.findAnyLocalByUsername("unconfirmed")).isEmpty();
    }

    @Test
    void aConfirmedSignUpWaitsForAnAdminToApproveItFromTheAdminPage() throws Exception {
        confirmedSignUp("approvable", "Because <b>reasons</b>");

        assertThat(actors.findAnyLocalByUsername("approvable")).isEmpty();
        mockMvc.perform(post("/login").with(csrf()).param("username", "approvable").param("password", PASSWORD))
                .andExpect(redirectedUrl("/login?error"));
        assertThat(signUps.findAwaitingApproval("approvable").orElseThrow().reason()).isEqualTo("Because <b>reasons</b>");

        var admin = adminSession();

        mockMvc.perform(get("/admin/sign-ups").session(admin))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("approvable")))
                .andExpect(content().string(containsString("Because &lt;b&gt;reasons&lt;/b&gt;")));

        var id = signUps.findAwaitingApproval("approvable").orElseThrow().id();
        mockMvc.perform(post("/admin/sign-ups/" + id + "/approve").session(admin).with(csrf()))
                .andExpect(redirectedUrl("/admin/sign-ups"));

        assertThat(actors.findLocalByUsername("approvable")).isPresent();
        assertThat(mailer.sentTo("approvable@mail.example").getLast().body()).contains("has been approved");
        mockMvc.perform(post("/login").with(csrf()).param("username", "approvable").param("password", PASSWORD))
                .andExpect(redirectedUrl("/"));

        mockMvc.perform(post("/admin/sign-ups/" + id + "/approve").session(admin).with(csrf()))
                .andExpect(status().isConflict());
    }

    @Test
    void anAdminCanRejectFromTheAdminPage() throws Exception {
        confirmedSignUp("rejectable", "");
        var admin = adminSession();
        var id = signUps.findAwaitingApproval("rejectable").orElseThrow().id();

        mockMvc.perform(post("/admin/sign-ups/" + id + "/reject").session(admin).with(csrf()))
                .andExpect(redirectedUrl("/admin/sign-ups"));

        assertThat(actors.findAnyLocalByUsername("rejectable")).isEmpty();
        assertThat(signUps.findAwaitingApproval("rejectable")).isEmpty();
        assertThat(mailer.sentTo("rejectable@mail.example").getLast().body()).contains("wasn't approved");
        // The username and address are free again.
        signUp("rejectable", "").andExpect(status().isOk());
    }

    @Test
    void theAdminApiListsAndApprovesASignUp() throws Exception {
        confirmedSignUp("apiapproved", "Let me in");
        signUp("apiunconfirmed", "").andExpect(status().isOk());
        var token = adminToken();
        var id = pendingId("apiapproved").toString();

        api(get(ADMIN_ACCOUNTS_V2 + "?status=pending"), token)
                .andExpect(jsonPath("$[*].username", hasItem("apiapproved")))
                .andExpect(jsonPath("$[*].username", not(hasItem("apiunconfirmed"))))
                .andExpect(jsonPath("$[?(@.id == '" + id + "')].approved").value(contains(false)))
                .andExpect(jsonPath("$[?(@.id == '" + id + "')].confirmed").value(contains(true)))
                .andExpect(jsonPath("$[?(@.id == '" + id + "')].invite_request").value(contains("Let me in")))
                .andExpect(jsonPath("$[?(@.id == '" + id + "')].email").value(contains("apiapproved@mail.example")))
                .andExpect(jsonPath("$[?(@.id == '" + id + "')].account.acct").value(contains("apiapproved")));
        api(get(ADMIN_ACCOUNTS + "?pending=true&username=APIAPP"), token)
                .andExpect(jsonPath("$[*].id").value(contains(id)));
        // Other lists leave sign-ups out, as do filters that can't match one.
        api(get(ADMIN_ACCOUNTS_V2 + "?origin=local"), token)
                .andExpect(jsonPath("$[*].id", not(hasItem(id))));
        api(get(ADMIN_ACCOUNTS_V2 + "?status=pending&origin=remote"), token)
                .andExpect(jsonPath("$.length()").value(0));
        api(get(ADMIN_ACCOUNTS + "/" + id), token)
                .andExpect(jsonPath("$.approved").value(false));

        api(post(ADMIN_ACCOUNTS + "/" + id + "/approve"), token)
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.approved").value(true))
                .andExpect(jsonPath("$.invite_request").value(nullValue()));
        assertThat(actors.findLocalByUsername("apiapproved").orElseThrow().id().toString()).isEqualTo(id);
        assertThat(mailer.sentTo("apiapproved@mail.example").getLast().body()).contains("has been approved");

        mockMvc.perform(post(ADMIN_ACCOUNTS + "/" + id + "/approve").header("Authorization", "Bearer " + token))
                .andExpect(status().isNotFound());
        mockMvc.perform(post(ADMIN_ACCOUNTS + "/" + id + "/reject").header("Authorization", "Bearer " + token))
                .andExpect(status().isNotFound());
    }

    @Test
    void theAdminApiRejectsASignUp() throws Exception {
        confirmedSignUp("apirejected", "");
        var token = adminToken();
        var id = pendingId("apirejected").toString();

        api(post(ADMIN_ACCOUNTS + "/" + id + "/reject"), token)
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.approved").value(false));

        assertThat(signUps.findAwaitingApproval("apirejected")).isEmpty();
        assertThat(mailer.sentTo("apirejected@mail.example").getLast().body()).contains("wasn't approved");
        mockMvc.perform(get(ADMIN_ACCOUNTS + "/" + id).header("Authorization", "Bearer " + token))
                .andExpect(status().isNotFound());
    }

    @Test
    void onlyAdminsCanSeeTheAdminPage() throws Exception {
        assertThat(accounts.signUp("notadmin", PASSWORD)).isTrue();
        var session = TestOAuth.logIn(mockMvc, "notadmin", PASSWORD);

        mockMvc.perform(get("/admin/sign-ups").session(session)).andExpect(status().isForbidden());
        mockMvc.perform(post("/admin/sign-ups/" + UUID.randomUUID() + "/approve").session(session).with(csrf()))
                .andExpect(status().isForbidden());
    }

    @Test
    void commandsListApproveAndReject() throws Exception {
        confirmedSignUp("bycommand", "Line one\nLine two");
        confirmedSignUp("rejectedbycommand", "");

        var list = new ListSignUpsCommand();
        list.wire(signUps);
        assertThat(run(list)).isZero();
        assertThat(out.toString()).contains("bycommand  bycommand@mail.example", "    Line one", "    Line two");

        var approve = new ApproveSignUpCommand();
        approve.wire(signUps);
        assertThat(run(approve, "BYCOMMAND")).isZero();
        assertThat(actors.findLocalByUsername("bycommand")).isPresent();
        assertThat(run(approve, "bycommand")).isOne();

        var reject = new RejectSignUpCommand();
        reject.wire(signUps);
        assertThat(run(reject, "rejectedbycommand")).isZero();
        assertThat(signUps.findAwaitingApproval("rejectedbycommand")).isEmpty();
        assertThat(run(reject, "nobodyatall")).isOne();
        assertThat(err.toString()).contains("No sign-up for nobodyatall");
    }

    @Test
    void anAppsTokenWaitsForApproval() throws Exception {
        var token = appSignUp("approvedfromapp");
        confirmAddress("approvedfromapp");

        verifyCredentials(token)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("Your login is currently pending approval"));
        assertThat(signUps.approve(pendingId("approvedfromapp"))).isTrue();

        verifyCredentials(token)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("approvedfromapp"));
    }

    @Test
    void anAppsTokenGoesWithARejectedSignUp() throws Exception {
        var token = appSignUp("rejectedfromapp");
        confirmAddress("rejectedfromapp");
        var id = pendingId("rejectedfromapp");

        assertThat(signUps.reject(id)).isTrue();

        assertThat(jdbc.sql("SELECT count(*) FROM oauth2_authorization WHERE principal_name = :id")
                .param("id", id.toString())
                .query(Long.class)
                .single()).isZero();
        verifyCredentials(token).andExpect(status().isUnauthorized());
    }

    private String appSignUp(String username) throws Exception {
        var body = mockMvc.perform(TestOAuth.signUpRequest(TestOAuth.appToken(mockMvc, "read write"), username, PASSWORD)
                        .param("reason", "From an app"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.access_token");
    }

    private void confirmAddress(String username) throws Exception {
        mockMvc.perform(post("/signup/verify").with(csrf())
                        .param("token", mailer.lastTokenSentTo(username + "@mail.example")))
                .andExpect(status().isOk());
    }

    private ResultActions verifyCredentials(String token) throws Exception {
        return mockMvc.perform(get("/api/v1/accounts/verify_credentials").header("Authorization", "Bearer " + token));
    }

    private void confirmedSignUp(String username, String reason) throws Exception {
        signUp(username, reason).andExpect(status().isOk());
        mockMvc.perform(post("/signup/verify").with(csrf())
                        .param("token", mailer.lastTokenSentTo(username + "@mail.example")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("admin has to approve")));
    }

    private ResultActions signUp(String username, String reason) throws Exception {
        return mockMvc.perform(post("/signup").with(csrf())
                .param("username", username)
                .param("email", username + "@mail.example")
                .param("password", PASSWORD)
                .param("confirmPassword", PASSWORD)
                .param("reason", reason));
    }

    private UUID pendingId(String username) {
        return jdbc.sql("SELECT id FROM pending_sign_up WHERE username = :username")
                .param("username", username)
                .query(UUID.class)
                .single();
    }

    private MockHttpSession adminSession() throws Exception {
        var username = "admin" + UUID.randomUUID().toString().substring(0, 8);
        assertThat(accounts.signUp(username, PASSWORD)).isTrue();
        accounts.setRole(actors.findLocalByUsername(username).orElseThrow().id(), Role.ADMIN_ID);
        return TestOAuth.logIn(mockMvc, username, PASSWORD);
    }

    private String adminToken() throws Exception {
        var username = "admin" + UUID.randomUUID().toString().substring(0, 8);
        assertThat(accounts.signUp(username, PASSWORD)).isTrue();
        accounts.setRole(actors.findLocalByUsername(username).orElseThrow().id(), Role.ADMIN_ID);
        return TestOAuth.userToken(mockMvc, username, PASSWORD, "admin:read:accounts admin:write:accounts");
    }

    private ResultActions api(MockHttpServletRequestBuilder request, String token) throws Exception {
        return mockMvc.perform(request.header("Authorization", "Bearer " + token)).andExpect(status().isOk());
    }

    private int run(Callable<Integer> command, String... args) {
        return new CommandLine(command)
                .setOut(new PrintWriter(out, true))
                .setErr(new PrintWriter(err, true))
                .execute(args);
    }
}
