package dev.biribiri.elysium.auth.internal;

import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.actor.InstanceProperties;
import dev.biribiri.elysium.mail.MailNotSentException;
import dev.biribiri.elysium.mail.Mailer;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

/**
 * Addresses that invited accounts give when signing up. The account exists straight away, but its address is only kept
 * once the link emailed to it is opened, so that nobody can give someone else's address. Until then the address waits in
 * {@code unconfirmed_email}, where it counts as taken, and it's removed when the link expires, as an unconfirmed sign-up
 * is.
 */
@Service
class InvitedAddresses {

    private final LocalAccounts accounts;
    private final ActorService actors;
    private final Mailer mailer;
    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;
    private final InstanceProperties instance;

    InvitedAddresses(
            LocalAccounts accounts,
            ActorService actors,
            Mailer mailer,
            JdbcClient jdbc,
            TransactionTemplate transaction,
            InstanceProperties instance) {
        this.accounts = accounts;
        this.actors = actors;
        this.mailer = mailer;
        this.jdbc = jdbc;
        this.transaction = transaction;
        this.instance = instance;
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
            jdbc.sql("DELETE FROM unconfirmed_email WHERE actor_id = :actorId").param("actorId", actorId).update();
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
            var held = jdbc.sql("DELETE FROM unconfirmed_email WHERE token_hash = :tokenHash RETURNING actor_id, email")
                    .param("tokenHash", SecretCodes.hash(token))
                    .query((rs, rowNum) -> new Held(rs.getObject("actor_id", UUID.class), rs.getString("email")))
                    .optional();
            held.ifPresent(found -> jdbc.sql("UPDATE account_credential SET email = :email WHERE actor_id = :actorId")
                    .param("actorId", found.actorId())
                    .param("email", found.email())
                    .update());
            return held.isPresent();
        }));
    }

    private static OffsetDateTime cutoff() {
        return Instant.now().minus(SignUps.CONFIRMATION_EXPIRY).atOffset(ZoneOffset.UTC);
    }

    private record Held(UUID actorId, String email) {
    }
}
