package dev.biribiri.elysium.auth.internal;

import com.jayway.jsonpath.JsonPath;
import dev.biribiri.elysium.RecordingMailer;
import dev.biribiri.elysium.TestAccounts;
import dev.biribiri.elysium.TestOAuth;
import dev.biribiri.elysium.TestcontainersConfiguration;
import dev.biribiri.elysium.actor.ActorService;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Sending a sign-up's confirmation email again, through {@code POST /api/v1/emails/confirmations}, with the token
 * {@code POST /api/v1/accounts} gave the app.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = {
        "elysium.instance.base-url=https://elysium.example",
        "elysium.registration.mode=open"
})
@AutoConfigureMockMvc
class EmailConfirmationIntegrationTests {

    private static final String PATH = "/api/v1/emails/confirmations";
    private static final String PASSWORD = "a long enough password";
    private static final String NOT_AWAITING = "This method is only available while the e-mail is awaiting confirmation";

    private static @Nullable String appToken;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ActorService actors;

    @Autowired
    private RecordingMailer mailer;

    @Autowired
    private JdbcClient jdbc;

    @BeforeEach
    void setUp() throws Exception {
        TestAccounts.makeSureAnAccountExists(actors);
        if (appToken == null) {
            appToken = TestOAuth.appToken(mockMvc, "read write");
        }
    }

    @Test
    void aNewLinkReplacesTheEarlierOne() throws Exception {
        var token = signUp("resends");
        var first = mailer.lastTokenSentTo("resends@mail.example");

        resend(token)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isEmpty());
        var second = mailer.lastTokenSentTo("resends@mail.example");
        assertThat(mailer.sentTo("resends@mail.example")).hasSize(2);
        assertThat(second).isNotEqualTo(first);

        confirm(first);
        verifyCredentials(token).andExpect(status().isForbidden());
        confirm(second);
        verifyCredentials(token).andExpect(status().isOk());

        resend(token)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value(NOT_AWAITING));
        assertThat(mailer.sentTo("resends@mail.example")).hasSize(2);
    }

    @Test
    void aNewLinkExpiresWhenTheFirstWouldHave() throws Exception {
        var token = signUp("resendsnearexpiry");
        jdbc.sql("UPDATE pending_sign_up SET created_at = now() - interval '23 hours' WHERE username = 'resendsnearexpiry'")
                .update();

        resend(token).andExpect(status().isOk());

        assertThat(jdbc.sql("""
                        SELECT created_at < now() - interval '22 hours' FROM pending_sign_up
                        WHERE username = 'resendsnearexpiry'
                        """)
                .query(Boolean.class)
                .single()).isTrue();
        assertThat(mailer.sentTo("resendsnearexpiry@mail.example").getLast().body())
                .contains("a day after the sign-up");
    }

    @Test
    void theLinkCanGoToANewAddress() throws Exception {
        var token = signUp("movesaddress");

        mockMvc.perform(post(PATH)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\": \"moved@mail.example\"}"))
                .andExpect(status().isOk());

        assertThat(jdbc.sql("SELECT email FROM pending_sign_up WHERE username = 'movesaddress'")
                .query(String.class)
                .single()).isEqualTo("moved@mail.example");
        confirm(mailer.lastTokenSentTo("moved@mail.example"));
        verifyCredentials(token)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("movesaddress"));
    }

    @Test
    void invalidAndTakenAddressesAreRefused() throws Exception {
        signUp("holdsaddress");
        var token = signUp("wantsaddress");

        resend(token, "nowhere")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.details.email[0].error").value("ERR_INVALID"));
        resend(token, "HOLDSADDRESS@mail.example")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.details.email[0].error").value("ERR_TAKEN"));
        // Only its own sign-up's email.
        assertThat(mailer.sentTo("holdsaddress@mail.example")).hasSize(1);

        // Its own address, written differently, isn't taken.
        resend(token, "WantsAddress@mail.example").andExpect(status().isOk());
        assertThat(mailer.sentTo("wantsaddress@mail.example")).hasSize(2);
    }

    @Test
    void onlyATokenForAWaitingSignUpWorks() throws Exception {
        mockMvc.perform(post(PATH))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", "Bearer"));
        resend("not a token").andExpect(status().isUnauthorized());
        resend(requireNonNull(appToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error")
                        .value("This method is only available to the application the user originally signed-up with"));

        var expired = signUp("expiresbeforeresend");
        jdbc.sql("UPDATE pending_sign_up SET created_at = now() - interval '2 days' WHERE username = 'expiresbeforeresend'")
                .update();
        resend(expired).andExpect(status().isUnauthorized());
        assertThat(mailer.sentTo("expiresbeforeresend@mail.example")).hasSize(1);
    }

    @Test
    void aFailedEmailLeavesTheEarlierLinkWorking() throws Exception {
        var token = signUp("resendfails");
        mailer.setFailing(true);
        try {
            resend(token, "elsewhere@mail.example").andExpect(status().isServiceUnavailable());
        } finally {
            mailer.setFailing(false);
        }

        confirm(mailer.lastTokenSentTo("resendfails@mail.example"));
        verifyCredentials(token).andExpect(status().isOk());
    }

    private String signUp(String username) throws Exception {
        var body = mockMvc.perform(TestOAuth.signUpRequest(requireNonNull(appToken), username, PASSWORD))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.access_token");
    }

    private ResultActions resend(String token) throws Exception {
        return mockMvc.perform(post(PATH).header("Authorization", "Bearer " + token));
    }

    private ResultActions resend(String token, String email) throws Exception {
        return mockMvc.perform(post(PATH)
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .param("email", email));
    }

    private void confirm(String token) throws Exception {
        mockMvc.perform(post("/signup/verify").with(csrf()).param("token", token));
    }

    private ResultActions verifyCredentials(String token) throws Exception {
        return mockMvc.perform(get("/api/v1/accounts/verify_credentials").header("Authorization", "Bearer " + token));
    }
}
