package dev.biribiri.elysium.auth.internal;

import dev.biribiri.elysium.actor.Actor;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.actor.InstanceProperties;
import dev.biribiri.elysium.auth.AccountSettings.Refused;
import dev.biribiri.elysium.mail.MailNotSentException;
import dev.biribiri.elysium.mail.Mailer;
import dev.biribiri.elysium.moderation.CanonicalEmailBlocks;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * An invited account's first address or a replacement address stays reserved until confirmed or expired.
 * Only the confirmed address can receive password reset links.
 */
@Service
class EmailConfirmations {

    static final String TAKEN = "That email address is already taken.";

    private final LocalAccounts accounts;
    private final ActorService actors;
    private final Mailer mailer;
    private final CanonicalEmailBlocks emailBlocks;
    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;
    private final InstanceProperties instance;

    EmailConfirmations(
            LocalAccounts accounts,
            ActorService actors,
            Mailer mailer,
            CanonicalEmailBlocks emailBlocks,
            JdbcClient jdbc,
            TransactionTemplate transaction,
            InstanceProperties instance) {
        this.accounts = accounts;
        this.actors = actors;
        this.mailer = mailer;
        this.emailBlocks = emailBlocks;
        this.jdbc = jdbc;
        this.transaction = transaction;
        this.instance = instance;
    }

    void change(Actor actor, String email, long generation) {
        if (!mailer.isConfigured()) {
            throw new Refused(HttpStatus.UNPROCESSABLE_CONTENT, "This server can't send confirmation emails.");
        }
        var token = transaction.execute(status -> {
            accounts.lockAccountCreation();
            accounts.removeExpiredSignUps();
            // A password reset since the password check must also cancel this request.
            if (jdbc.sql("""
                            SELECT actor_id FROM account_credential
                            WHERE actor_id = :id AND login_generation = :generation AND disabled_at IS NULL FOR UPDATE
                            """)
                    .param("id", actor.id()).param("generation", generation).query(UUID.class).optional().isEmpty()) {
                throw new Refused(HttpStatus.UNPROCESSABLE_CONTENT, "Please sign in again.");
            }
            jdbc.sql("DELETE FROM unconfirmed_email WHERE actor_id = :id").param("id", actor.id()).update();
            if (accounts.isEmailTaken(email)) {
                throw new Refused(HttpStatus.UNPROCESSABLE_CONTENT, TAKEN);
            }
            return hold(actor.id(), email);
        });
        send(actor.id(), actor.username(), email, Objects.requireNonNull(token));
    }

    /**
     * Holds an address for an account until it's confirmed, in the caller's transaction, which has to hold
     * {@link LocalAccounts#lockAccountCreation} and have checked that the address is free.
     *
     * @return the code for the link that confirms it, which {@link #send} emails once the transaction has committed
     */
    String hold(UUID actorId, String email) {
        var token = SecretCodes.generate();
        jdbc.sql("INSERT INTO unconfirmed_email (actor_id, email, token_hash) VALUES (:actorId, :email, :tokenHash)")
                .param("actorId", actorId)
                .param("email", email)
                .param("tokenHash", SecretCodes.hash(token))
                .update();
        return token;
    }

    /**
     * Emails the link that confirms a held address.
     *
     * @throws MailNotSentException if the email couldn't be sent, in which case the address is no longer held, since
     *                              nothing could confirm it
     */
    void send(UUID actorId, String username, String email, String token) {
        var link = UriComponentsBuilder.fromUri(instance.baseUrl())
                .path(SecurityConfig.SIGNUP_VERIFY_PATH)
                .queryParam("token", token)
                .build()
                .toUri();
        try {
            mailer.send(email, "Confirm your email address for " + instance.accountDomain(), """
                    Someone, hopefully you, gave this email address for the account @%s on %s.

                    To confirm it, open this link:
                    %s

                    The link stops working after a day. If this wasn't you, ignore this email, and the address won't \
                    be kept.
                    """.formatted(username, instance.accountDomain(), link));
        } catch (RuntimeException e) {
            jdbc.sql("DELETE FROM unconfirmed_email WHERE actor_id = :actorId AND token_hash = :hash")
                    .param("actorId", actorId).param("hash", SecretCodes.hash(token)).update();
            throw e;
        }
    }

    /**
     * Finds the account that an emailed link would confirm an address for, if the link still works.
     *
     * @return its username
     */
    Optional<String> findUnconfirmed(@Nullable String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        return jdbc.sql("SELECT actor_id FROM unconfirmed_email WHERE token_hash = :tokenHash AND created_at > :cutoff")
                .param("tokenHash", SecretCodes.hash(token))
                .param("cutoff", cutoff())
                .query(UUID.class)
                .optional()
                .flatMap(actors::findAnyLocalById)
                .map(actor -> actor.username());
    }

    /**
     * Keeps the address that an emailed link is for as its account's own.
     *
     * @return whether the link still worked
     */
    boolean confirm(@Nullable String token) {
        if (token == null || token.isBlank()) {
            return false;
        }
        return Boolean.TRUE.equals(transaction.execute(status -> {
            // Nothing else can take a held address, but an expired one is free, and may have been taken since.
            accounts.lockAccountCreation();
            accounts.removeExpiredSignUps();
            // Lock in the same order as a password change, which cancels pending confirmations.
            jdbc.sql("""
                            SELECT actor_id FROM account_credential
                            WHERE actor_id = (SELECT actor_id FROM unconfirmed_email WHERE token_hash = :hash)
                            FOR UPDATE
                            """)
                    .param("hash", SecretCodes.hash(token)).query(UUID.class).optional();
            var held = jdbc.sql("DELETE FROM unconfirmed_email WHERE token_hash = :tokenHash RETURNING actor_id, email")
                    .param("tokenHash", SecretCodes.hash(token))
                    .query((rs, rowNum) -> new Held(rs.getObject("actor_id", UUID.class), rs.getString("email")))
                    .optional();
            held.ifPresent(found -> {
                jdbc.sql("UPDATE account_credential SET email = :email WHERE actor_id = :actorId")
                        .param("actorId", found.actorId())
                        .param("email", found.email())
                        .update();
                accounts.removePasswordResets(found.actorId());
                // Suspending could only block the address the account had then.
                if (actors.findAnyLocalById(found.actorId()).filter(Actor::isSuspended).isPresent()) {
                    emailBlocks.createForSuspended(found.actorId(), found.email());
                }
            });
            return held.isPresent();
        }));
    }

    private static OffsetDateTime cutoff() {
        return Instant.now().minus(SignUps.CONFIRMATION_EXPIRY).atOffset(ZoneOffset.UTC);
    }

    private record Held(UUID actorId, String email) {
    }
}
