package dev.biribiri.elysium.auth.internal;

import dev.biribiri.elysium.TestAccounts;
import dev.biribiri.elysium.TestcontainersConfiguration;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.auth.Role;
import dev.biribiri.elysium.auth.TokenPrincipal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.opaqueToken;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = "elysium.instance.base-url=https://elysium.example")
@AutoConfigureMockMvc
class UnmappedPathsIntegrationTests {

    private static final String PASSWORD = "a long enough password";
    private static final AtomicInteger nextAccount = new AtomicInteger();

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private LocalAccounts accounts;

    @Autowired
    private ActorService actors;

    @BeforeEach
    void makeSureAnAccountExists() {
        TestAccounts.makeSureAnAccountExists(actors);
    }

    // Pages

    @Test
    void aPathThatDoesNotExistIsNotFoundRatherThanForbidden() throws Exception {
        mockMvc.perform(get("/not-a-real-path")).andExpect(status().isNotFound());
        mockMvc.perform(post("/not-a-real-path").with(csrf())).andExpect(status().isNotFound());
        mockMvc.perform(get("/not-a-real-path").session(logIn(Role.USER_ID))).andExpect(status().isNotFound());
        mockMvc.perform(get("/admin/not-a-real-page").session(logIn(Role.USER_ID)))
                .andExpect(status().isNotFound());
    }

    @Test
    void aMissingCsrfTokenOnAPathThatDoesNotExistIsNotFound() throws Exception {
        mockMvc.perform(post("/not-a-real-path")).andExpect(status().isNotFound());
    }

    @Test
    void aPathThatExistsIsStillForbidden() throws Exception {
        mockMvc.perform(get("/admin").session(logIn(Role.USER_ID))).andExpect(status().isForbidden());
        mockMvc.perform(post("/settings")).andExpect(status().isForbidden());
    }

    @Test
    void aPathThatExistsForAnotherMethodIsStillForbidden() throws Exception {
        mockMvc.perform(delete("/settings").with(csrf()).session(logIn(Role.USER_ID)))
                .andExpect(status().isForbidden());
    }

    @Test
    void pathsHandledBySecurityFiltersAreStillForbiddenWithoutACsrfToken() throws Exception {
        for (var path : new String[]{"/login", "/logout", "/login/two-factor"}) {
            mockMvc.perform(post(path)).andExpect(status().isForbidden());
        }
    }

    // Client API

    @Test
    void anApiPathThatDoesNotExistIsNotFoundWithOrWithoutAToken() throws Exception {
        mockMvc.perform(get("/api/v1/not-a-real-endpoint")).andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/not-a-real-endpoint").header("Authorization", "Bearer not-a-token"))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/not-a-real-endpoint").with(token(Set.of("read"))))
                .andExpect(status().isNotFound());
    }

    @Test
    void anApiPathThatExistsStillNeedsATokenAndItsScopes() throws Exception {
        mockMvc.perform(get("/api/v1/accounts/verify_credentials"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("The access token is invalid"));
        mockMvc.perform(post("/api/v1/featured_tags").param("name", "cats").with(token(Set.of("read"))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("This action is outside the authorized scopes"));
    }

    @Test
    void anApiMethodThatAnEndpointDoesNotSupportIsNotTreatedAsMissing() throws Exception {
        mockMvc.perform(delete("/api/v1/instance")).andExpect(status().isUnauthorized());
        mockMvc.perform(delete("/api/v1/instance").with(token(Set.of("read"))))
                .andExpect(status().isMethodNotAllowed());
    }

    // Helpers

    private MockHttpSession logIn(String role) throws Exception {
        var username = "unmapped" + nextAccount.incrementAndGet();
        assertThat(accounts.createAccount(username, PASSWORD)).isPresent();
        accounts.setRole(actors.findLocalByUsername(username).orElseThrow().id(), role);
        var session = new MockHttpSession();
        mockMvc.perform(post("/login").with(csrf()).session(session)
                        .param("username", username)
                        .param("password", PASSWORD))
                .andExpect(status().is3xxRedirection())
                .andExpect(result -> assertThat(result.getResponse().getRedirectedUrl()).doesNotContain("error"));
        return session;
    }

    private static RequestPostProcessor token(Set<String> scopes) {
        return opaqueToken().principal(new TokenPrincipal("test", Optional.empty(), scopes,
                Instant.now(), Instant.now().plusSeconds(3600), "test", Set.of()));
    }
}
