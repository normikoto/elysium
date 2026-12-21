package dev.biribiri.elysium.auth.internal;

import com.jayway.jsonpath.JsonPath;
import dev.biribiri.elysium.TestAccounts;
import dev.biribiri.elysium.TestOAuth;
import dev.biribiri.elysium.TestcontainersConfiguration;
import dev.biribiri.elysium.actor.ActorService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class PleromaTwoFactorIntegrationTests {

    private static final String PASSWORD = "a long enough password";
    private static final String SETTINGS = "/api/pleroma/accounts/mfa";
    private static final String CODES = SETTINGS + "/backup_codes";
    private static final String SETUP = SETTINGS + "/setup/totp";
    private static final String CONFIRM = SETTINGS + "/confirm/totp";
    private static final String TOTP = SETTINGS + "/totp";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private LocalAccounts accounts;
    @Autowired
    private ActorService actors;
    @Autowired
    private TwoFactorAccounts twoFactor;

    @BeforeEach
    void makeSureAnAccountExists() {
        TestAccounts.makeSureAnAccountExists(actors);
    }

    @Test
    void turnsOnInTheOrderPleromaFeUsesAndKeepsTheCodesItShowed() throws Exception {
        var user = account();
        var token = token(user, "read write");
        var browser = TestOAuth.logIn(mvc, user.username(), PASSWORD);
        assertOn(token, false);

        var codes = codes(token);
        assertThat(codes).hasSize(TwoFactorAccounts.RECOVERY_CODE_COUNT);
        assertOn(token, false);
        var response = read(token, SETUP).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.provisioning_uri").value(startsWith("otpauth://totp/")))
                .andReturn().getResponse().getContentAsString();
        var secret = twoFactor.pendingSecret(user.id()).orElseThrow();
        assertThat(JsonPath.<String>read(response, "$.key")).isEqualTo(Base32.encode(secret));
        assertThat(JsonPath.<String>read(response, "$.provisioning_uri")).contains("secret=" + Base32.encode(secret));
        assertOn(token, false);

        var code = currentCode(secret);
        confirm(token, PASSWORD, code).andExpect(status().isOk()).andExpect(content().json("{}"));

        assertOn(token, true);
        mvc.perform(get("/settings/two-factor").accept(MediaType.TEXT_HTML).session(browser))
                .andExpect(redirectedUrl("/login"));
        logInWithCode(user, codes.getFirst()).andExpect(redirectedUrl("/"));
        // The code that turned it on can't also log in.
        logInWithCode(user, code).andExpect(redirectedUrl("/login/two-factor?error"));
    }

    @Test
    void needsAUserAndAccountScopes() throws Exception {
        var user = account();
        var read = token(user, "read:accounts");
        var write = token(user, "write:accounts");
        mvc.perform(get(SETTINGS)).andExpect(status().isUnauthorized());
        read("Bearer " + TestOAuth.appToken(mvc, "read"), SETTINGS).andExpect(status().isUnprocessableContent());
        read(write, SETTINGS).andExpect(status().isForbidden());
        read(read, CODES).andExpect(status().isForbidden());
        read(read, SETUP).andExpect(status().isForbidden());
        confirm(read, PASSWORD, "123456").andExpect(status().isForbidden());
        turnOff(read, PASSWORD).andExpect(status().isForbidden());
        assertThat(twoFactor.recoveryCodesLeft(user.id())).isZero();
        assertThat(twoFactor.pendingSecret(user.id())).isEmpty();
    }

    @Test
    void refusesToTurnOnWithAnErrorStatus() throws Exception {
        var user = account();
        var token = token(user, "read write");
        confirm(token, PASSWORD, "123456").andExpect(status().isUnprocessableContent());
        read(token, SETUP).andExpect(status().isOk());
        var secret = twoFactor.pendingSecret(user.id()).orElseThrow();
        // Without recovery codes, losing the phone would lock them out.
        confirm(token, PASSWORD, currentCode(secret)).andExpect(status().isUnprocessableContent());
        codes(token);
        confirm(token, "wrong", currentCode(secret)).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error").value("Incorrect password."));
        confirm(token, PASSWORD, TotpCodes.code(secret, TotpCodes.step(Instant.now()) + 5))
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.error").exists());
        assertOn(token, false);
    }

    @Test
    void confirmingWithoutCodesOrFromAnEndedGenerationChangesNothing() {
        var id = account().id();
        var secret = TotpCodes.newSecret();
        twoFactor.startSetup(id, secret);
        var step = TotpCodes.step(Instant.now());
        var generation = accounts.loginGeneration(id).orElseThrow();
        assertThat(twoFactor.confirmWithPreparedCodes(id, secret, step, generation)).isFalse();
        assertThat(twoFactor.isEnabled(id)).isFalse();
        twoFactor.createRecoveryCodes(id);
        accounts.resetPassword(id, "another password");
        assertThat(twoFactor.confirmWithPreparedCodes(id, secret, step, generation)).isFalse();
        assertThat(twoFactor.isEnabled(id)).isFalse();
    }

    @Test
    void turningOffNeedsThePasswordAndReportsAWrongOneOnASuccessfulAnswer() throws Exception {
        var user = account();
        var token = token(user, "read write");
        enable(user);
        turnOff(token, "wrong").andExpect(status().isOk())
                .andExpect(jsonPath("$.error").value("Incorrect password."));
        assertOn(token, true);
        turnOff(token, PASSWORD).andExpect(status().isOk()).andExpect(content().json("{}"))
                .andExpect(jsonPath("$.error").doesNotExist());
        assertOn(token, false);
        assertThat(twoFactor.recoveryCodesLeft(user.id())).isZero();
    }

    @Test
    void turningOffAcceptsJson() throws Exception {
        var user = account();
        var token = token(user, "read write");
        enable(user);
        mvc.perform(delete(TOTP).header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isOk());
        assertOn(token, false);
    }

    @Test
    void onceOnSetupIsRefusedButCodesCanBeReplaced() throws Exception {
        var user = account();
        var token = token(user, "read write");
        var old = enable(user);
        var secret = twoFactor.enabledSecret(user.id()).orElseThrow();
        read(token, SETUP).andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.error").exists());
        assertThat(twoFactor.enabledSecret(user.id())).contains(secret);

        var codes = codes(token);
        assertThat(twoFactor.useRecoveryCode(user.id(), old.getFirst())).isFalse();
        assertThat(twoFactor.useRecoveryCode(user.id(), codes.getFirst())).isTrue();
    }

    @Test
    void turningOnFromTheWebPageDiscardsCodesAnAppCreated() throws Exception {
        var user = account();
        var prepared = codes(token(user, "write"));
        enable(user);
        assertThat(twoFactor.recoveryCodesLeft(user.id())).isEqualTo(TwoFactorAccounts.RECOVERY_CODE_COUNT);
        assertThat(twoFactor.useRecoveryCode(user.id(), prepared.getFirst())).isFalse();
    }

    /**
     * Turns it on as the web page does.
     */
    private List<String> enable(User user) {
        var secret = TotpCodes.newSecret();
        assertThat(twoFactor.startSetup(user.id(), secret)).isTrue();
        var generation = accounts.loginGeneration(user.id()).orElseThrow();
        return twoFactor.confirm(user.id(), secret, TotpCodes.step(Instant.now()) - 10, generation)
                .orElseThrow().recoveryCodes();
    }

    private void assertOn(String token, boolean on) throws Exception {
        read(token, SETTINGS).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.settings.enabled").value(on))
                .andExpect(jsonPath("$.settings.totp").value(on));
    }

    private List<String> codes(String token) throws Exception {
        return JsonPath.read(read(token, CODES).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andReturn().getResponse().getContentAsString(), "$.codes");
    }

    private ResultActions read(String token, String path) throws Exception {
        return mvc.perform(get(path).header("Authorization", token));
    }

    private ResultActions confirm(String token, String password, String code) throws Exception {
        return mvc.perform(multipart(CONFIRM).header("Authorization", token)
                .param("password", password).param("code", code));
    }

    private ResultActions turnOff(String token, String password) throws Exception {
        return mvc.perform(multipart(HttpMethod.DELETE, TOTP).header("Authorization", token).param("password", password));
    }

    private ResultActions logInWithCode(User user, String code) throws Exception {
        var session = new MockHttpSession();
        mvc.perform(post("/login").with(csrf()).session(session)
                        .param("username", user.username()).param("password", PASSWORD))
                .andExpect(redirectedUrl("/login/two-factor"));
        return mvc.perform(post("/login/two-factor").with(csrf()).session(session).param("code", code));
    }

    private static String currentCode(byte[] secret) {
        return TotpCodes.code(secret, TotpCodes.step(Instant.now()));
    }

    private User account() {
        var username = "u" + UUID.randomUUID().toString().replace("-", "").substring(0, 25);
        accounts.createAccount(username, PASSWORD).orElseThrow();
        return new User(actors.findLocalByUsername(username).orElseThrow().id(), username);
    }

    private String token(User user, String scope) throws Exception {
        return "Bearer " + TestOAuth.userToken(mvc, user.username(), PASSWORD, scope);
    }

    private record User(UUID id, String username) {
    }
}
