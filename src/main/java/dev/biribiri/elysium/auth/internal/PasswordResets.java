package dev.biribiri.elysium.auth.internal;

import dev.biribiri.elysium.actor.Actor;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.actor.InstanceProperties;
import dev.biribiri.elysium.auth.PasswordResetLimitException;
import dev.biribiri.elysium.auth.PasswordResetRequests;
import dev.biribiri.elysium.mail.Mailer;
import jakarta.servlet.http.HttpServletRequest;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Links emailed to reset a forgotten password. Only an account's confirmed address gets one, and only while the account
 * is active and its login isn't disabled. Opening the link changes nothing, since mail scanners open links. Choosing a
 * new password through it does what {@link LocalAccounts#resetPassword} does, and the link stops working. Two-factor login
 * stays on, so the new password alone doesn't log anyone in to an account that has it.
 */
@Service
class PasswordResets implements PasswordResetRequests {

    static final Duration EXPIRY = Duration.ofHours(1);

    private static final Logger log = LoggerFactory.getLogger(PasswordResets.class);

    /**
     * An account whose link works: active, with its login allowed.
     */
    private static final String USABLE = """
            SELECT r.actor_id FROM password_reset r
            JOIN account_credential c ON c.actor_id = r.actor_id
            WHERE r.token_hash = :tokenHash AND r.created_at > :cutoff AND c.disabled_at IS NULL
            """;

    private final LocalAccounts accounts;
    private final ActorService actors;
    private final Mailer mailer;
    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;
    private final InstanceProperties instance;
    private final AuthRateLimits limits;
    private final Set<Thread> sending = ConcurrentHashMap.newKeySet();

    PasswordResets(
            LocalAccounts accounts,
            ActorService actors,
            Mailer mailer,
            JdbcClient jdbc,
            TransactionTemplate transaction,
            InstanceProperties instance,
            AuthRateLimits limits) {
        this.accounts = accounts;
        this.actors = actors;
        this.mailer = mailer;
        this.jdbc = jdbc;
        this.transaction = transaction;
        this.instance = instance;
        this.limits = limits;
    }

    /**
     * Whether a link could be sent at all, which needs an SMTP server.
     */
    boolean isAvailable() {
        return mailer.isConfigured();
    }

    @Override
    public void request(HttpServletRequest request, @Nullable String email) {
        var wait = limits.beginPasswordReset(request);
        if (wait.isPresent()) {
            throw new PasswordResetLimitException(wait.get());
        }
        if (email == null || !isAvailable()) {
            return;
        }
        var address = email.strip();
        if (!SignUps.isValidEmail(address)) {
            return;
        }
        try {
            // Looking the address up and sending to it happen after answering, so that the answer takes as long whether
            // or not there's an account, and whether or not the SMTP server is slow.
            var thread = Thread.ofVirtual().name("password-reset").unstarted(() -> {
                try {
                    send(address);
                } catch (RuntimeException e) {
                    log.warn("Couldn't send a password reset email: {}", e.getMessage());
                } finally {
                    sending.remove(Thread.currentThread());
                }
            });
            sending.add(thread);
            try {
                thread.start();
            } catch (RuntimeException e) {
                sending.remove(thread);
                throw e;
            }
        } catch (RuntimeException e) {
            limits.passwordResetNotCounted(request);
            throw e;
        }
    }

    private void send(String address) {
        var found = jdbc.sql("""
                        SELECT actor_id, email FROM account_credential
                        WHERE lower(email) = lower(:email) AND disabled_at IS NULL
                        """)
                .param("email", address)
                .query((rs, rowNum) -> new Account(rs.getObject("actor_id", UUID.class), rs.getString("email")))
                .optional();
        var actor = found.flatMap(account -> actors.findLocalById(account.actorId()));
        if (found.isEmpty() || actor.isEmpty() || !limits.tryPasswordResetEmail(actor.get().id())) {
            return;
        }
        var token = SecretCodes.generate();
        // Confirmation can change the address between the lookup and issuing the link. Lock the credential
        // so that a change either prevents this link or invalidates it.
        var issued = jdbc.sql("""
                        INSERT INTO password_reset (actor_id, token_hash)
                        SELECT actor_id, :tokenHash FROM account_credential
                        WHERE actor_id = :actorId AND email = :email FOR UPDATE
                        ON CONFLICT (actor_id) DO UPDATE SET token_hash = EXCLUDED.token_hash, created_at = now()
                        """)
                .param("actorId", actor.get().id())
                .param("email", found.get().email())
                .param("tokenHash", SecretCodes.hash(token))
                .update();
        if (issued == 0) {
            return;
        }
        mailer.send(found.get().email(), "Reset your password on " + instance.accountDomain(),
                body(actor.get(), token));
    }

    private String body(Actor actor, String token) {
        var link = UriComponentsBuilder.fromUri(instance.baseUrl())
                .path(SecurityConfig.PASSWORD_RESET_VERIFY_PATH)
                .queryParam("token", token)
                .build()
                .toUri();
        return """
                Someone, hopefully you, asked to reset the password for the account @%s on %s.

                To choose a new password, open this link:
                %s

                The link stops working after an hour. If this wasn't you, ignore this email, and your password won't \
                change.
                """.formatted(actor.username(), instance.accountDomain(), link);
    }

    /**
     * Finds the account that an emailed link would reset the password of, if the link still works.
     *
     * @return its username
     */
    Optional<String> findAccount(@Nullable String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        return jdbc.sql(USABLE)
                .param("tokenHash", SecretCodes.hash(token))
                .param("cutoff", cutoff())
                .query(UUID.class)
                .optional()
                .flatMap(actors::findLocalById)
                .map(Actor::username);
    }

    /**
     * Replaces the password of the account that an emailed link is for, ends its login sessions, and revokes its
     * applications' access. The link stops working.
     *
     * @return whether the link still worked
     * @throws IllegalArgumentException     if the password isn't valid
     * @throws PasswordHashingBusyException if too many passwords are being hashed already
     */
    boolean reset(@Nullable String token, @Nullable String password) {
        // Checked before hashing, so that made-up links cost nothing.
        if (token == null || findAccount(token).isEmpty()) {
            return false;
        }
        var hash = accounts.hash(password);
        var tokenHash = SecretCodes.hash(token);
        return Boolean.TRUE.equals(transaction.execute(status -> {
            // Deleting it first means two uses of one link can't both change the password.
            var actorId = jdbc.sql("WITH usable AS (" + USABLE + """
                            FOR UPDATE OF c)
                            DELETE FROM password_reset WHERE token_hash = :tokenHash
                              AND actor_id IN (SELECT actor_id FROM usable)
                            RETURNING actor_id
                            """)
                    .param("tokenHash", tokenHash)
                    .param("cutoff", cutoff())
                    .query(UUID.class)
                    .optional()
                    .filter(id -> actors.findLocalById(id).isPresent());
            actorId.ifPresent(id -> accounts.replacePassword(id, hash));
            return actorId.isPresent();
        }));
    }

    /**
     * Removes links that have expired, which would otherwise stay until the account asked for another.
     */
    void removeExpired() {
        jdbc.sql("DELETE FROM password_reset WHERE created_at <= :cutoff").param("cutoff", cutoff()).update();
    }

    /**
     * Waits for the emails being sent in the background, so that tests can tell when one won't come.
     */
    void awaitSending() throws InterruptedException {
        for (var thread : List.copyOf(sending)) {
            thread.join();
        }
    }

    private static OffsetDateTime cutoff() {
        return Instant.now().minus(EXPIRY).atOffset(ZoneOffset.UTC);
    }

    private record Account(UUID actorId, String email) {
    }
}
