package dev.biribiri.elysium;

import dev.biribiri.elysium.auth.TokenPrincipal;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.opaqueToken;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = "elysium.instance.base-url=https://elysium.example")
@AutoConfigureMockMvc
class SuggestionsIntegrationTests {

    private static final Set<String> SCOPES = Set.of("read:accounts");

    @Autowired
    private MockMvc mvc;

    @Test
    void listsNoSuggestions() throws Exception {
        for (var path : new String[]{"/api/v2/suggestions", "/api/v1/suggestions"}) {
            mvc.perform(get(path).param("limit", "5").with(user()))
                    .andExpect(status().isOk())
                    .andExpect(content().string("[]"));
        }
    }

    @Test
    void removingASuggestionDoesNothing() throws Exception {
        mvc.perform(delete("/api/v1/suggestions/" + UUID.randomUUID()).with(user()))
                .andExpect(status().isOk())
                .andExpect(content().string("{}"));
        mvc.perform(delete("/api/v1/suggestions/not-an-id").with(user()))
                .andExpect(status().isOk())
                .andExpect(content().string("{}"));
    }

    @Test
    void needsAUser() throws Exception {
        mvc.perform(get("/api/v2/suggestions").with(token(null, SCOPES)))
                .andExpect(status().isUnprocessableContent());
        mvc.perform(delete("/api/v1/suggestions/" + UUID.randomUUID()).with(token(null, SCOPES)))
                .andExpect(status().isUnprocessableContent());
    }

    @Test
    void needsTheScope() throws Exception {
        mvc.perform(get("/api/v2/suggestions").with(token(UUID.randomUUID(), Set.of("read:statuses"))))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v2/suggestions")).andExpect(status().isUnauthorized());
        mvc.perform(delete("/api/v1/suggestions/" + UUID.randomUUID())
                        .with(token(UUID.randomUUID(), Set.of("write:accounts"))))
                .andExpect(status().isOk());
    }

    private static RequestPostProcessor user() {
        return token(UUID.randomUUID(), SCOPES);
    }

    private static RequestPostProcessor token(@Nullable UUID actor, Set<String> scopes) {
        return opaqueToken().principal(new TokenPrincipal("test", Optional.ofNullable(actor), scopes,
                Instant.now(), Instant.now().plusSeconds(3600), "test", Set.of()));
    }
}
