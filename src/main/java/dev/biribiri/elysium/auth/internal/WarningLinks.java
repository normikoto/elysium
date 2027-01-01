package dev.biribiri.elysium.auth.internal;

import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.actor.InstanceProperties;
import dev.biribiri.elysium.moderation.AccountWarning;
import dev.biribiri.elysium.moderation.Warnings;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

/**
 * Links emailed with a warning, which show it and take an appeal without logging in, since a suspended or disabled account
 * can't. They work for as long as the warning can be appealed, including to see what became of the appeal.
 */
@Service
class WarningLinks {

    private final JdbcClient jdbc;
    private final Warnings warnings;
    private final ActorService actors;
    private final InstanceProperties instance;

    WarningLinks(JdbcClient jdbc, Warnings warnings, ActorService actors, InstanceProperties instance) {
        this.jdbc = jdbc;
        this.warnings = warnings;
        this.actors = actors;
        this.instance = instance;
    }

    /**
     * Makes a link to a warning. An earlier one stops working, since only its hash was kept.
     */
    URI create(UUID warningId) {
        var token = SecretCodes.generate();
        jdbc.sql("""
                        INSERT INTO warning_link (warning_id, token_hash) VALUES (:warningId, :tokenHash)
                        ON CONFLICT (warning_id) DO UPDATE SET token_hash = EXCLUDED.token_hash, created_at = now()
                        """)
                .param("warningId", warningId)
                .param("tokenHash", SecretCodes.hash(token))
                .update();
        return UriComponentsBuilder.fromUri(instance.baseUrl())
                .path(SecurityConfig.WARNING_LINK_PATH)
                .queryParam("token", token)
                .build()
                .toUri();
    }

    /**
     * @return the warning a link is to, if the link still works
     */
    Optional<AccountWarning> find(@Nullable String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        return jdbc.sql("SELECT warning_id FROM warning_link WHERE token_hash = :tokenHash")
                .param("tokenHash", SecretCodes.hash(token))
                .query(UUID.class)
                .optional()
                .flatMap(warnings::find)
                .filter(warning -> Instant.now().isBefore(warning.appealableUntil()))
                // A deleted account's warnings are only removed once its cleanup runs.
                .filter(warning -> actors.findAnyLocalById(warning.targetId())
                        .filter(account -> !account.isDeleted()).isPresent());
    }

    /**
     * Removes links that have stopped working. Each was made after its warning, so none that works is removed.
     */
    void removeExpired() {
        jdbc.sql("DELETE FROM warning_link WHERE created_at <= :cutoff")
                .param("cutoff", Instant.now().minus(AccountWarning.APPEAL_WINDOW).atOffset(ZoneOffset.UTC))
                .update();
    }
}
