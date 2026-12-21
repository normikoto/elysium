package dev.biribiri.elysium;

import com.eatthepath.otp.TimeBasedOneTimePasswordGenerator;
import com.jayway.jsonpath.JsonPath;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.auth.internal.PasswordHashingBusyException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Each test uses its own addresses and usernames, because the limits' counts last for the whole context.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = {"elysium.registration.mode=open", "elysium.rate-limit.enabled=true"})
@AutoConfigureMockMvc
class RateLimitIntegrationTests {

    private static final String PASSWORD = "a long enough password";
    private static final String WRONG_PASSWORD = "not the right password";

    private static final AtomicInteger nextAddress = new AtomicInteger();

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private ActorService actors;

    @Autowired
    private RecordingMailer mailer;

    @MockitoSpyBean
    private PasswordEncoder passwordEncoder;

    @BeforeEach
    void makeSureAnAccountExists() {
        TestAccounts.makeSureAnAccountExists(actors);
    }

    @Test
    void pleromaPasswordChecksShareTheLoginLimit() throws Exception {
        createAccount("pleromalimit");
        var token = TestOAuth.userToken(mockMvc, "pleromalimit", PASSWORD, "write");
        var address = newAddress();
        failLogins(4, "pleromalimit", address);
        mockMvc.perform(from(address, post("/api/pleroma/move_account")).header("Authorization", "Bearer " + token)
                        .param("password", WRONG_PASSWORD))
                .andExpect(status().isOk()).andExpect(jsonPath("$.error").value("Incorrect password."));
        clearInvocations(passwordEncoder);
        mockMvc.perform(from(address, post("/api/pleroma/delete_account")).header("Authorization", "Bearer " + token)
                        .param("password", PASSWORD))
                .andExpect(status().isTooManyRequests()).andExpect(header().exists("Retry-After"));
        logIn("pleromalimit", PASSWORD, address).andExpect(status().isTooManyRequests());
        verify(passwordEncoder, never()).matches(any(), any());
    }

    @Test
    void pleromaTwoFactorChecksShareTheLoginLimits() throws Exception {
        createAccount("pleromacodes");
        var token = "Bearer " + TestOAuth.userToken(mockMvc, "pleromacodes", PASSWORD, "write");
        for (var path : new String[]{"backup_codes", "setup/totp"}) {
            mockMvc.perform(get("/api/pleroma/accounts/mfa/" + path).header("Authorization", token))
                    .andExpect(status().isOk());
        }
        var confirm = "/api/pleroma/accounts/mfa/confirm/totp";
        var address = newAddress();
        for (var i = 0; i < 5; i++) {
            mockMvc.perform(from(address, post(confirm)).header("Authorization", token)
                            .param("password", PASSWORD).param("code", "wrong"))
                    .andExpect(status().isUnprocessableContent());
        }
        mockMvc.perform(from(address, post(confirm)).header("Authorization", token)
                        .param("password", PASSWORD).param("code", "wrong"))
                .andExpect(status().isTooManyRequests()).andExpect(header().exists(HttpHeaders.RETRY_AFTER));

        // Passwords are counted separately from codes, so this address still has its password attempts.
        failLogins(5, "pleromacodes", address);
        mockMvc.perform(from(address, delete("/api/pleroma/accounts/mfa/totp")).header("Authorization", token)
                        .param("password", PASSWORD))
                .andExpect(status().isTooManyRequests()).andExpect(header().exists(HttpHeaders.RETRY_AFTER));
    }

    @Test
    void limitsEmailChangesByAccount() throws Exception {
        createAccount("emailchanges");
        var token = TestOAuth.userToken(mockMvc, "emailchanges", PASSWORD, "write:accounts");
        for (int i = 0; i < 5; i++) {
            mockMvc.perform(from(newAddress(), post("/api/pleroma/change_email")).header("Authorization", "Bearer " + token)
                            .param("password", PASSWORD).param("email", "newaddress@example.org"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("success"));
        }
        mockMvc.perform(from(newAddress(), post("/api/pleroma/change_email")).header("Authorization", "Bearer " + token)
                        .param("password", PASSWORD).param("email", "another@example.org"))
                .andExpect(status().isTooManyRequests()).andExpect(header().exists("Retry-After"));
    }

    @Test
    void emailChangesThatCouldNotBeSentDoNotCount() throws Exception {
        createAccount("unsentchanges");
        var token = TestOAuth.userToken(mockMvc, "unsentchanges", PASSWORD, "write:accounts");
        mailer.setFailing(true);
        try {
            for (int i = 0; i < 5; i++) {
                mockMvc.perform(from(newAddress(), post("/api/pleroma/change_email"))
                                .header("Authorization", "Bearer " + token)
                                .param("password", PASSWORD).param("email", "unsent@example.org"))
                        .andExpect(status().isServiceUnavailable());
            }
        } finally {
            mailer.setFailing(false);
        }
        mockMvc.perform(from(newAddress(), post("/api/pleroma/change_email")).header("Authorization", "Bearer " + token)
                        .param("password", PASSWORD).param("email", "unsent@example.org"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("success"));
    }

    @Test
    void turnsAwayLoginsOverTheLimitWithoutHashing() throws Exception {
        createAccount("blockedlogin");
        var address = newAddress();
        failLogins(5, "blockedlogin", address);
        clearInvocations(passwordEncoder);

        // Even the correct password doesn't work during this time, or guesses could still be tested.
        logIn("blockedlogin", PASSWORD, address)
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"));

        verify(passwordEncoder, never()).matches(any(), any());
    }

    @Test
    void anotherAddressCanStillLogIn() throws Exception {
        createAccount("otheraddress");
        failLogins(5, "otheraddress", newAddress());

        logIn("otheraddress", PASSWORD, newAddress())
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/"));
    }

    @Test
    void aSuccessfulLoginClearsEarlierFailures() throws Exception {
        createAccount("clearsfailures");
        var address = newAddress();
        failLogins(4, "clearsfailures", address);

        logIn("clearsfailures", PASSWORD, address).andExpect(redirectedUrl("/"));

        failLogins(5, "clearsfailures", address);
        logIn("clearsfailures", PASSWORD, address).andExpect(status().isTooManyRequests());
    }

    @Test
    void aBusyServerSaysSoWithoutUsingUpLoginAttempts() throws Exception {
        createAccount("busylimit");
        var address = newAddress();
        doThrow(new PasswordHashingBusyException()).when(passwordEncoder).matches(any(), any());

        for (var i = 0; i < 6; i++) {
            logIn("busylimit", PASSWORD, address).andExpect(redirectedUrl("/login?busy"));
        }
        mockMvc.perform(get("/login").param("busy", ""))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("The server is busy")));

        Mockito.reset(passwordEncoder);
        logIn("busylimit", PASSWORD, address).andExpect(redirectedUrl("/"));
    }

    @Test
    void requestsWithoutACsrfTokenDontUseUpLoginAttempts() throws Exception {
        createAccount("nocsrflimit");
        var address = newAddress();

        for (var i = 0; i < 6; i++) {
            mockMvc.perform(from(address, post("/login"))
                            .param("username", "nocsrflimit")
                            .param("password", WRONG_PASSWORD))
                    .andExpect(status().isForbidden());
        }

        logIn("nocsrflimit", PASSWORD, address).andExpect(redirectedUrl("/"));
    }

    @Test
    void aServerErrorDoesntUseUpLoginAttempts() throws Exception {
        createAccount("errorlimit");
        var address = newAddress();
        doThrow(new IllegalStateException("failed")).when(passwordEncoder).matches(any(), any());

        for (var i = 0; i < 6; i++) {
            assertThatThrownBy(() -> logIn("errorlimit", PASSWORD, address))
                    .isInstanceOf(IllegalStateException.class);
        }

        Mockito.reset(passwordEncoder);
        logIn("errorlimit", PASSWORD, address).andExpect(redirectedUrl("/"));
    }

    @Test
    void spacesAroundAUsernameDontGetAroundItsLimit() throws Exception {
        createAccount("paddedname");
        var address = newAddress();

        // Spring Security trims the username, so this tests the real account's password.
        logIn(" paddedname ", PASSWORD, address).andExpect(redirectedUrl("/"));

        failLogins(3, "paddedname ", address);
        failLogins(2, " paddedname", address);
        logIn(" paddedname ", PASSWORD, address).andExpect(status().isTooManyRequests());
        logIn("paddedname", PASSWORD, address).andExpect(status().isTooManyRequests());
    }

    @Test
    void turnsAwaySignUpsOverTheLimit() throws Exception {
        var address = newAddress();
        for (var i = 0; i < 5; i++) {
            signUp("limitedsignup" + i, PASSWORD, address).andExpect(redirectedUrl("/login?registered"));
        }

        signUp("toomanysignups", PASSWORD, address)
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(content().string(containsString("Too many sign-ups")));

        assertThat(actors.findLocalByUsername("toomanysignups")).isEmpty();
    }

    @Test
    void appsShareTheSignUpLimit() throws Exception {
        var address = newAddress();
        var appToken = TestOAuth.appToken(mockMvc, "write");
        for (var i = 0; i < 5; i++) {
            signUp("sharedlimit" + i, PASSWORD, address).andExpect(redirectedUrl("/login?registered"));
        }

        mockMvc.perform(from(address, TestOAuth.signUpRequest(appToken, "sharedlimitapp", PASSWORD))
                        .param("invite_code", TestAccounts.invite(jdbc)))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"));
        assertThat(actors.findAnyLocalByUsername("sharedlimitapp")).isEmpty();
    }

    @Test
    void limitsConfirmationEmailsBySignUpFromAnyAddress() throws Exception {
        var appToken = TestOAuth.appToken(mockMvc, "write");
        var body = mockMvc.perform(from(newAddress(), TestOAuth.signUpRequest(appToken, "resendslimited", PASSWORD)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String token = JsonPath.read(body, "$.access_token");
        for (var i = 0; i < 5; i++) {
            mockMvc.perform(from(newAddress(), post("/api/v1/emails/confirmations")
                            .header("Authorization", "Bearer " + token)))
                    .andExpect(status().isOk());
        }

        mockMvc.perform(from(newAddress(), post("/api/v1/emails/confirmations").header("Authorization", "Bearer " + token)))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"));
    }

    @Test
    void resendsToAnAddressShareTheSignUpLimit() throws Exception {
        var address = newAddress();
        var appToken = TestOAuth.appToken(mockMvc, "write");
        var body = mockMvc.perform(from(address, TestOAuth.signUpRequest(appToken, "probesaddresses", PASSWORD)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String token = JsonPath.read(body, "$.access_token");
        for (var i = 0; i < 4; i++) {
            mockMvc.perform(from(address, post("/api/v1/emails/confirmations")
                            .header("Authorization", "Bearer " + token)
                            .param("email", "probed" + i + "@mail.example")))
                    .andExpect(status().isOk());
        }

        // The sign-up has asked for only 4 emails, so this is the address's limit.
        mockMvc.perform(from(address, post("/api/v1/emails/confirmations")
                        .header("Authorization", "Bearer " + token)
                        .param("email", "probed4@mail.example")))
                .andExpect(status().isTooManyRequests());
    }

    @Test
    void takenUsernamesCountAsSignUpAttempts() throws Exception {
        createAccount("probedname");
        var address = newAddress();
        for (var i = 0; i < 5; i++) {
            signUp("probedname", PASSWORD, address).andExpect(status().isUnprocessableContent());
        }

        signUp("probedname", PASSWORD, address).andExpect(status().isTooManyRequests());
    }

    @Test
    void invalidSignUpsDontCount() throws Exception {
        var address = newAddress();
        for (var i = 0; i < 6; i++) {
            mockMvc.perform(from(address, post("/signup")).with(csrf())
                            .param("invite", TestAccounts.invite(jdbc))
                            .param("username", "mistyped")
                            .param("password", PASSWORD)
                            .param("confirmPassword", PASSWORD + "!"))
                    .andExpect(status().isUnprocessableContent());
        }

        signUp("mistyped", PASSWORD, address).andExpect(redirectedUrl("/login?registered"));
    }

    @Test
    void aBusyServerSaysSoWithoutUsingUpSignUpAttempts() throws Exception {
        var address = newAddress();
        doThrow(new PasswordHashingBusyException()).when(passwordEncoder).encode(any());

        for (var i = 0; i < 6; i++) {
            signUp("busysignup", PASSWORD, address)
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(content().string(containsString("The server is busy")));
        }
        assertThat(actors.findLocalByUsername("busysignup")).isEmpty();

        Mockito.reset(passwordEncoder);
        signUp("busysignup", PASSWORD, address).andExpect(redirectedUrl("/login?registered"));
    }

    @Test
    void aServerErrorDoesntUseUpSignUpAttempts() throws Exception {
        var address = newAddress();
        doThrow(new IllegalStateException("failed")).when(passwordEncoder).encode(any());

        for (var i = 0; i < 6; i++) {
            assertThatThrownBy(() -> signUp("errorsignup", PASSWORD, address))
                    .hasRootCauseInstanceOf(IllegalStateException.class);
        }

        Mockito.reset(passwordEncoder);
        signUp("errorsignup", PASSWORD, address).andExpect(redirectedUrl("/login?registered"));
    }

    @Test
    void turnsAwayAppRegistrationsOverTheLimitAsJson() throws Exception {
        var address = newAddress();
        for (var i = 0; i < 30; i++) {
            registerApp(address, "urn:ietf:wg:oauth:2.0:oob").andExpect(status().isOk());
        }

        registerApp(address, "urn:ietf:wg:oauth:2.0:oob")
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.error").value("Too many requests"));
        registerApp(newAddress(), "urn:ietf:wg:oauth:2.0:oob").andExpect(status().isOk());
    }

    @Test
    void turnsAwayApiRequestsWithoutATokenOverTheLimitAsJson() throws Exception {
        createAccount("anonymousapi");
        var token = TestOAuth.userToken(mockMvc, "anonymousapi", PASSWORD, "read");
        var address = newAddress();
        for (var i = 0; i < 300; i++) {
            mockMvc.perform(from(address, get("/api/v1/custom_emojis"))).andExpect(status().isOk());
        }

        mockMvc.perform(from(address, get("/api/v1/accounts/lookup").param("acct", "anonymousapi")))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.error").value("Too many requests"));
        mockMvc.perform(from(address, get("/api/v1/accounts/lookup").param("acct", "anonymousapi"))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk());
        mockMvc.perform(from(address, get("/api/v1/accounts/verify_credentials"))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer not-a-token"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(from(newAddress(), get("/api/v1/accounts/lookup").param("acct", "anonymousapi")))
                .andExpect(status().isOk());
    }

    @Test
    void invalidAppRegistrationsDontCount() throws Exception {
        var address = newAddress();
        for (var i = 0; i < 40; i++) {
            registerApp(address, "relative/path").andExpect(status().isUnprocessableContent());
        }

        registerApp(address, "urn:ietf:wg:oauth:2.0:oob").andExpect(status().isOk());
    }

    @Test
    void wrongPasswordsOnTheDeletePageCountAgainstTheAccount() throws Exception {
        var username = "deletelimit" + nextAddress.incrementAndGet();
        createAccount(username);
        var session = TestOAuth.logIn(mockMvc, username, PASSWORD);
        var address = newAddress();

        for (var i = 0; i < 5; i++) {
            mockMvc.perform(from(address, post("/settings/delete-account")).session(session).with(csrf())
                            .param("password", WRONG_PASSWORD))
                    .andExpect(status().isUnprocessableContent());
        }

        mockMvc.perform(from(address, post("/settings/delete-account")).session(session).with(csrf())
                        .param("password", PASSWORD))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists(HttpHeaders.RETRY_AFTER));
        logIn(username, PASSWORD, address).andExpect(status().isTooManyRequests());
        assertThat(actors.findLocalByUsername(username)).isPresent();
    }

    @Test
    void wrongTwoFactorCodesCountAgainstTheAccount() throws Exception {
        var username = "codelimit" + nextAddress.incrementAndGet();
        createAccount(username);
        var secret = "12345678901234567890".getBytes(StandardCharsets.US_ASCII);
        jdbc.sql("""
                        UPDATE account_credential SET totp_secret = :secret, totp_enabled_at = now()
                        WHERE actor_id IN (SELECT id FROM actor WHERE username = :username)
                        """)
                .param("secret", secret)
                .param("username", username)
                .update();
        var address = newAddress();

        var session = new MockHttpSession();
        mockMvc.perform(from(address, post("/login")).session(session).with(csrf())
                        .param("username", username)
                        .param("password", PASSWORD))
                .andExpect(redirectedUrl("/login/two-factor"));
        for (var i = 0; i < 5; i++) {
            mockMvc.perform(from(address, post("/login/two-factor")).session(session).with(csrf()).param("code", "wrong"))
                    .andExpect(status().is3xxRedirection());
        }

        // The password still works, since codes are counted separately, but even the right code doesn't.
        var again = new MockHttpSession();
        mockMvc.perform(from(address, post("/login")).session(again).with(csrf())
                        .param("username", username)
                        .param("password", PASSWORD))
                .andExpect(redirectedUrl("/login/two-factor"));
        var code = new TimeBasedOneTimePasswordGenerator().generateOneTimePasswordString(
                new SecretKeySpec(secret, "HmacSHA1"), Instant.now(), Locale.ROOT);
        mockMvc.perform(from(address, post("/login/two-factor")).session(again).with(csrf()).param("code", code))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists(HttpHeaders.RETRY_AFTER));
    }

    @Test
    void limitsFeedsPerAddress() throws Exception {
        createAccount("feedreader");
        var address = newAddress();
        // Both formats, and accounts that don't exist, count toward the one limit.
        var paths = new String[]{
                "/users/feedreader.rss", "/users/feedreader.atom", "/users/feedreader.feed.json", "/users/nobody.rss"};
        for (var i = 0; i < 60; i++) {
            mockMvc.perform(from(address, get(paths[i % 4])))
                    .andExpect(status().is(i % 4 == 3 ? 404 : 200));
        }

        mockMvc.perform(from(address, get("/users/feedreader.rss")))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists(HttpHeaders.RETRY_AFTER));
        mockMvc.perform(from(newAddress(), get("/users/feedreader.rss"))).andExpect(status().isOk());
    }

    @Test
    void limitsPasswordResetsPerAddress() throws Exception {
        var address = newAddress();
        // Both ways of asking count toward the one limit, whether or not the address has an account.
        for (var i = 0; i < 5; i++) {
            var email = "reset" + i + "@mail.example";
            if (i % 2 == 0) {
                mockMvc.perform(from(address, post("/auth/password")).param("email", email))
                        .andExpect(status().isNoContent());
            } else {
                mockMvc.perform(from(address, post("/password-reset")).with(csrf()).param("email", email))
                        .andExpect(status().isOk());
            }
        }

        mockMvc.perform(from(address, post("/auth/password")).param("email", "reset@mail.example"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists(HttpHeaders.RETRY_AFTER));
        mockMvc.perform(from(address, post("/password-reset")).with(csrf()).param("email", "reset@mail.example"))
                .andExpect(status().isTooManyRequests())
                .andExpect(content().string(containsString("Too many attempts")));
        mockMvc.perform(from(newAddress(), post("/auth/password")).param("email", "reset@mail.example"))
                .andExpect(status().isNoContent());
    }

    private void createAccount(String username) throws Exception {
        signUp(username, PASSWORD, newAddress()).andExpect(redirectedUrl("/login?registered"));
    }

    private void failLogins(int count, String username, String address) throws Exception {
        for (var i = 0; i < count; i++) {
            logIn(username, WRONG_PASSWORD, address).andExpect(redirectedUrl("/login?error"));
        }
    }

    private ResultActions logIn(String username, String password, String address) throws Exception {
        return mockMvc.perform(from(address, post("/login")).with(csrf())
                .param("username", username)
                .param("password", password));
    }

    private ResultActions registerApp(String address, String redirectUri) throws Exception {
        return mockMvc.perform(from(address, post("/api/v1/apps")).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .param("client_name", "Rate limited app")
                .param("redirect_uris", redirectUri));
    }

    private ResultActions signUp(String username, String password, String address) throws Exception {
        return mockMvc.perform(from(address, post("/signup")).with(csrf())
                .param("invite", TestAccounts.invite(jdbc))
                .param("username", username)
                .param("password", password)
                .param("confirmPassword", password));
    }

    private static MockHttpServletRequestBuilder from(String address, MockHttpServletRequestBuilder request) {
        return request.with(mock -> {
            mock.setRemoteAddr(address);
            return mock;
        });
    }

    /**
     * An address in a range that's not private, from the block reserved for benchmarking.
     */
    private static String newAddress() {
        var n = nextAddress.incrementAndGet();
        return "198.18." + (n / 256) + "." + (n % 256);
    }
}
