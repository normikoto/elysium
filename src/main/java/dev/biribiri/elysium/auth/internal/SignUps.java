package dev.biribiri.elysium.auth.internal;

import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.actor.ActorSql;
import dev.biribiri.elysium.actor.IdPage;
import dev.biribiri.elysium.actor.InstanceProperties;
import dev.biribiri.elysium.actor.RegistrationProperties;
import dev.biribiri.elysium.auth.PendingAccount;
import dev.biribiri.elysium.auth.Role;
import dev.biribiri.elysium.mail.MailNotSentException;
import dev.biribiri.elysium.mail.Mailer;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

/**
 * Sign-ups from the sign-up page. One with an invite creates an account straight away, and an address it gives waits in
 * {@link EmailConfirmations} until it's confirmed. One without waits in
 * {@code pending_sign_up} until its email address is confirmed, and then until an admin approves it if the registration mode
 * asks for that. A pending sign-up has no actor, so nothing else on the server can see it, and it can't log in.
 */
@Service
class SignUps {

    static final int MAX_EMAIL_LENGTH = 254;
    static final int MAX_REASON_LENGTH = 1000;

    /**
     * How long a link to confirm an address works. An unconfirmed sign-up holds on to its username and address until then,
     * so this can't be very long. The sign-up pages and emails say "a day".
     */
    static final Duration CONFIRMATION_EXPIRY = Duration.ofDays(1);

    /**
     * Only catches typing mistakes. Whether an address works is decided by confirming it. It refuses the characters of
     * display names, groups, and lists, which JavaMail would otherwise read as a different mailbox, such as
     * {@code x<alice@example.com>}, letting one mailbox hold any number of sign-ups. Control characters would reach the
     * terminal through {@code list-sign-ups}.
     */
    private static final Pattern EMAIL = Pattern.compile("%1$s+@%1$s+\\.%1$s+"
            .formatted("[^\\s\\p{Cntrl}@<>()\\[\\],;:\\\\\"]"));

    private static final DateTimeFormatter EXPIRY_TIME =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'", Locale.ROOT).withZone(ZoneOffset.UTC);

    private static final Logger log = LoggerFactory.getLogger(SignUps.class);

    private final LocalAccounts accounts;
    private final ActorService actors;
    private final Invites invites;
    private final EmailConfirmations emailConfirmations;
    private final Mailer mailer;
    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;
    private final RegistrationProperties registration;
    private final InstanceProperties instance;

    SignUps(
            LocalAccounts accounts,
            ActorService actors,
            Invites invites,
            EmailConfirmations emailConfirmations,
            Mailer mailer,
            JdbcClient jdbc,
            TransactionTemplate transaction,
            RegistrationProperties registration,
            InstanceProperties instance) {
        this.accounts = accounts;
        this.actors = actors;
        this.invites = invites;
        this.emailConfirmations = emailConfirmations;
        this.mailer = mailer;
        this.jdbc = jdbc;
        this.transaction = transaction;
        this.registration = registration;
        this.instance = instance;
    }

    static boolean isValidEmail(@Nullable String email) {
        return email != null && email.length() <= MAX_EMAIL_LENGTH && EMAIL.matcher(email).matches();
    }

    /**
     * Whether an invited sign-up can give an address, which needs an SMTP server to confirm it.
     */
    boolean invitesTakeEmail() {
        return mailer.isConfigured();
    }

    /**
     * Creates an account with an invite. An address is emailed a link, and only kept once that's opened.
     *
     * @param email the address it gives, already checked with {@link #isValidEmail}, or null for none. It's ignored
     *              unless {@link #invitesTakeEmail}.
     * @throws InviteUnusableException      if the invite doesn't work, in which case nothing is created
     * @throws FirstAccountRefusedException if no other account exists yet
     * @throws PasswordHashingBusyException if too many passwords are being hashed already
     */
    Invited signUpWithInvite(String invite, String username, String password, @Nullable String email) {
        return signUpWithInvite(UUID.randomUUID(), invite, username, password, email);
    }

    /**
     * Creates an account with an invite, under an ID chosen beforehand: see {@link LocalAccounts#create}.
     */
    Invited signUpWithInvite(UUID actorId, String invite, String username, String password, @Nullable String email) {
        var hash = accounts.hash(password);
        var address = invitesTakeEmail() ? email : null;
        var token = new AtomicReference<@Nullable String>();
        try {
            var created = accounts.create(actorId, username, hash, null, false, () -> {
                invites.use(invite);
                if (address != null) {
                    if (accounts.isEmailTaken(address)) {
                        throw new EmailTakenException();
                    }
                    token.set(emailConfirmations.hold(actorId, address));
                }
            });
            if (created.isEmpty()) {
                return Invited.USERNAME_TAKEN;
            }
        } catch (EmailTakenException e) {
            return Invited.EMAIL_TAKEN;
        }

        var code = token.get();
        if (address == null || code == null) {
            return Invited.CREATED;
        }
        try {
            emailConfirmations.send(actorId, username, address, code);
        } catch (RuntimeException e) {
            // The account has been committed, so it stays, without an address.
            log.warn("Couldn't email an invited account the link to confirm its address", e);
            return Invited.CREATED_EMAIL_NOT_SENT;
        }
        return Invited.CREATED;
    }

    /**
     * Stores a sign-up without an invite, and emails a link to confirm its address.
     *
     * @param reason why they want to join, for an admin to read, or null
     * @throws MailNotSentException         if the email couldn't be sent, in which case nothing is stored
     * @throws PasswordHashingBusyException if too many passwords are being hashed already
     */
    Requested request(String username, String email, String password, @Nullable String reason) {
        return request(UUID.randomUUID(), username, email, password, reason);
    }

    /**
     * Stores a sign-up as {@link #request(String, String, String, String)} does, under the ID its account will get.
     */
    Requested request(UUID id, String username, String email, String password, @Nullable String reason) {
        var hash = accounts.hash(password);
        var token = SecretCodes.generate();
        var result = transaction.execute(status -> {
            accounts.lockAccountCreation();
            accounts.removeExpiredSignUps();
            // Suspended and deleted accounts keep their usernames.
            if (actors.findAnyLocalByUsername(username).isPresent() || accounts.isUsernamePending(username)) {
                return Requested.USERNAME_TAKEN;
            }
            if (accounts.isEmailTaken(email)) {
                return Requested.EMAIL_TAKEN;
            }
            jdbc.sql("""
                            INSERT INTO pending_sign_up (id, username, email, password_hash, reason, verification_token_hash)
                            VALUES (:id, :username, :email, :hash, :reason, :tokenHash)
                            """)
                    .param("id", id)
                    .param("username", username)
                    .param("email", email)
                    .param("hash", hash)
                    .param("reason", reason == null || reason.isBlank() ? null : reason.strip())
                    .param("tokenHash", SecretCodes.hash(token))
                    .update();
            return Requested.SENT;
        });
        if (result != Requested.SENT) {
            return result;
        }

        try {
            mailer.send(email, "Confirm your email address for " + instance.accountDomain(), confirmationEmail(username, token, "The link stops working after a day."));
        } catch (RuntimeException e) {
            // Nobody can confirm it, and it would hold on to the username and address until it expired.
            jdbc.sql("DELETE FROM pending_sign_up WHERE id = :id").param("id", id).update();
            throw e;
        }
        return Requested.SENT;
    }

    /**
     * Emails a sign-up that's waiting for its address to be confirmed a new link, and stops the earlier one from working. The
     * new link expires when the first one would have, a day after the sign-up, so that resending can't hold on to a
     * username or address for longer.
     *
     * @param email the address to use from now on, already checked with {@link #isValidEmail}, or null to keep its own
     * @throws MailNotSentException if the email couldn't be sent, in which case nothing changes
     */
    Resent resend(UUID id, @Nullable String email) {
        var found = pendingById(id).filter(pending -> !pending.confirmed() && pending.createdAt().isAfter(cutoff().toInstant()));
        if (found.isEmpty()) {
            return Resent.NOT_WAITING;
        }
        var pending = found.get();
        var address = email == null ? pending.email() : email;
        // Its own row has the address it already gave, in any case.
        var newAddress = !address.equalsIgnoreCase(pending.email());
        // Checked here as well, so that a taken address doesn't get an email. An expired sign-up stays until the next
        // cleanup, and would otherwise still hold on to its address here.
        if (newAddress) {
            accounts.removeExpiredSignUps();
            if (accounts.isEmailTaken(address)) {
                return Resent.EMAIL_TAKEN;
            }
        }

        // Sending first means a failure leaves the earlier link working. The update below can still find the sign-up gone,
        // or the address taken, and then the new link never works, which is no worse than the earlier one expiring.
        var token = SecretCodes.generate();
        mailer.send(address, "Confirm your email address for " + instance.accountDomain(),
                confirmationEmail(pending.username(), token, "The link stops working at %s, a day after the sign-up."
                        .formatted(EXPIRY_TIME.format(pending.createdAt().plus(CONFIRMATION_EXPIRY)))));
        return transaction.execute(status -> {
            if (newAddress) {
                accounts.lockAccountCreation();
                accounts.removeExpiredSignUps();
                if (accounts.isEmailTaken(address)) {
                    return Resent.EMAIL_TAKEN;
                }
            }
            var updated = jdbc.sql("""
                            UPDATE pending_sign_up
                            SET email = :email, verification_token_hash = :tokenHash
                            WHERE id = :id AND verified_at IS NULL AND created_at > :cutoff
                            """)
                    .param("id", id)
                    .param("email", address)
                    .param("tokenHash", SecretCodes.hash(token))
                    .param("cutoff", cutoff())
                    .update() > 0;
            return updated ? Resent.SENT : Resent.NOT_WAITING;
        });
    }

    /**
     * Finds the sign-up that an emailed link is for, if it still works.
     */
    Optional<Pending> findUnconfirmed(@Nullable String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        return jdbc.sql("""
                        SELECT * FROM pending_sign_up
                        WHERE verification_token_hash = :tokenHash AND created_at > :cutoff
                        """)
                .param("tokenHash", SecretCodes.hash(token))
                .param("cutoff", cutoff())
                .query((rs, rowNum) -> pending(rs))
                .optional();
    }

    /**
     * Confirms a sign-up's email address. It becomes an account unless an admin has to approve it first.
     *
     * @throws FirstAccountRefusedException if no other account exists
     */
    Confirmed confirm(@Nullable String token) {
        var found = findUnconfirmed(token);
        if (found.isEmpty()) {
            return Confirmed.NOT_FOUND;
        }
        var pending = found.get();
        if (registration.approvalRequired()) {
            var confirmed = jdbc.sql("""
                            UPDATE pending_sign_up
                            SET verified_at = now(), verification_token_hash = NULL
                            WHERE id = :id AND verification_token_hash IS NOT NULL
                            """)
                    .param("id", pending.id())
                    .update() > 0;
            return confirmed ? Confirmed.AWAITING_APPROVAL : Confirmed.NOT_FOUND;
        }
        return complete(pending, false) ? Confirmed.CREATED : Confirmed.NOT_FOUND;
    }

    /**
     * Whether a sign-up with this ID is still waiting, and for what.
     */
    Optional<Waiting> waiting(UUID id) {
        var cutoff = cutoff().toInstant();
        return pendingById(id).flatMap(pending -> {
            if (pending.confirmed()) {
                return Optional.of(Waiting.FOR_APPROVAL);
            }
            // An expired one stays until the next cleanup, but its link no longer works, so nothing is waiting.
            return pending.createdAt().isAfter(cutoff) ? Optional.of(Waiting.FOR_CONFIRMATION) : Optional.empty();
        });
    }

    /**
     * @return the sign-ups that have confirmed their address and are waiting for an admin, oldest first
     */
    List<Pending> awaitingApproval() {
        return jdbc.sql("SELECT * FROM pending_sign_up WHERE verified_at IS NOT NULL ORDER BY verified_at, id")
                .query((rs, rowNum) -> pending(rs))
                .list();
    }

    /**
     * Finds a sign-up that's waiting for an admin, by the username it asked for.
     */
    Optional<Pending> findAwaitingApproval(String username) {
        return jdbc.sql("SELECT * FROM pending_sign_up WHERE verified_at IS NOT NULL AND lower(username) = lower(:username)")
                .param("username", username)
                .query((rs, rowNum) -> pending(rs))
                .optional();
    }

    /**
     * Lists sign-ups waiting for an admin, for the admin API, which pages them by ID.
     *
     * @param usernamePrefix only those whose username starts with this, ignoring case, or null
     * @param email          only the one with this address, ignoring case, or null
     */
    List<PendingAccount> awaitingApproval(@Nullable String usernamePrefix, @Nullable String email, IdPage page) {
        var sql = new StringBuilder("SELECT * FROM pending_sign_up WHERE verified_at IS NOT NULL");
        var parameters = new HashMap<String, Object>();
        if (usernamePrefix != null) {
            sql.append(" AND lower(username) LIKE :prefix ESCAPE '\\'");
            parameters.put("prefix", ActorSql.usernamePrefixPattern(usernamePrefix));
        }
        if (email != null) {
            sql.append(" AND lower(email) = :email");
            parameters.put("email", email.toLowerCase(Locale.ROOT));
        }
        sql.append(page.cursors("id", parameters)).append(page.orderAndLimit("id", parameters));
        return page.newestFirst(jdbc.sql(sql.toString())
                .params(parameters)
                .query((rs, rowNum) -> pending(rs).forAdmins())
                .list());
    }

    /**
     * Finds a sign-up that's waiting for an admin, by its ID.
     */
    Optional<PendingAccount> findAwaitingApproval(UUID id) {
        return pendingById(id).filter(Pending::confirmed).map(Pending::forAdmins);
    }

    /**
     * Turns a sign-up that's waiting for an admin into an account, and tells them by email.
     *
     * @return whether it was waiting, and has become an account
     * @throws FirstAccountRefusedException if no other account exists
     */
    boolean approve(UUID id) {
        return pendingById(id).filter(Pending::confirmed).map(pending -> complete(pending, true)).orElse(false);
    }

    /**
     * Removes a sign-up that's waiting for an admin, and tells them by email.
     *
     * @return whether it was waiting
     */
    boolean reject(UUID id) {
        var removed = jdbc.sql("""
                        WITH removed AS (
                            DELETE FROM pending_sign_up WHERE id = :id AND verified_at IS NOT NULL
                            RETURNING id, username, email
                        ), tokens AS (
                        """ + LocalAccounts.REMOVE_SIGN_UP_TOKENS + """
                        )
                        SELECT username, email FROM removed
                        """)
                .param("id", id)
                .query((rs, rowNum) -> new String[]{rs.getString("username"), rs.getString("email")})
                .optional();
        removed.ifPresent(found -> sendQuietly(found[1], "Your sign-up for " + instance.accountDomain(), """
                Your request for the account @%s on %s wasn't approved.
                """.formatted(found[0], instance.accountDomain())));
        return removed.isPresent();
    }

    private boolean complete(Pending pending, boolean approved) {
        Optional<Role> created;
        try {
            // The account takes the sign-up's ID, which an app that signed them up already holds a token for.
            created = accounts.create(pending.id(), pending.username(), pending.passwordHash(), pending.email(), false, () -> {
                // Removing it first frees its username and address for the account. Nothing removed means another
                // request completed or rejected it first.
                var removed = jdbc.sql("DELETE FROM pending_sign_up WHERE id = :id")
                        .param("id", pending.id())
                        .update();
                if (removed == 0) {
                    throw new AlreadyHandledException();
                }
            });
        } catch (AlreadyHandledException e) {
            return false;
        }
        if (created.isEmpty()) {
            return false;
        }
        if (approved) {
            sendQuietly(pending.email(), "Your account on " + instance.accountDomain() + " is ready", """
                    Your account @%s on %s has been approved. You can log in at %s
                    """.formatted(pending.username(), instance.accountDomain(), loginUrl()));
        }
        return true;
    }

    private Optional<Pending> pendingById(UUID id) {
        return jdbc.sql("SELECT * FROM pending_sign_up WHERE id = :id")
                .param("id", id)
                .query((rs, rowNum) -> pending(rs))
                .optional();
    }

    /**
     * For messages that only tell someone what's already happened, which a failure to send shouldn't undo.
     */
    private void sendQuietly(String to, String subject, String body) {
        try {
            mailer.send(to, subject, body);
        } catch (MailNotSentException e) {
            log.warn("Couldn't email a sign-up about its result", e);
        }
    }

    /**
     * @param expiry when the link stops working, as a sentence
     */
    private String confirmationEmail(String username, String token, String expiry) {
        var link = UriComponentsBuilder.fromUri(instance.baseUrl())
                .path(SecurityConfig.SIGNUP_VERIFY_PATH)
                .queryParam("token", token)
                .build()
                .toUri();
        var next = registration.approvalRequired()
                ? "After that, an admin has to approve the account before you can log in."
                : "After that, you can log in.";
        return """
                Someone, hopefully you, asked for the account @%s on %s with this email address.

                To confirm it, open this link:
                %s

                %s %s If this wasn't you, ignore this email, and no account will be made.
                """.formatted(username, instance.accountDomain(), link, next, expiry);
    }

    private String loginUrl() {
        return instance.resolve(SecurityConfig.LOGIN_PATH).toString();
    }

    private OffsetDateTime cutoff() {
        return Instant.now().minus(CONFIRMATION_EXPIRY).atOffset(ZoneOffset.UTC);
    }

    private static Pending pending(ResultSet rs) throws SQLException {
        var verifiedAt = rs.getTimestamp("verified_at");
        return new Pending(
                rs.getObject("id", UUID.class),
                rs.getString("username"),
                rs.getString("email"),
                rs.getString("password_hash"),
                rs.getString("reason"),
                rs.getTimestamp("created_at").toInstant(),
                verifiedAt == null ? null : verifiedAt.toInstant());
    }

    private static final class AlreadyHandledException extends RuntimeException {

        AlreadyHandledException() {
            super(null, null, false, false);
        }
    }

    /**
     * Thrown inside the transaction, to undo creating the account.
     */
    private static final class EmailTakenException extends RuntimeException {

        EmailTakenException() {
            super(null, null, false, false);
        }
    }

    enum Invited {
        CREATED,
        /**
         * The account was created, but without the address it gave, since the link to confirm it couldn't be sent.
         */
        CREATED_EMAIL_NOT_SENT,
        USERNAME_TAKEN,
        EMAIL_TAKEN
    }

    enum Requested {
        SENT, USERNAME_TAKEN, EMAIL_TAKEN
    }

    enum Resent {
        SENT, NOT_WAITING, EMAIL_TAKEN
    }

    enum Confirmed {
        CREATED, AWAITING_APPROVAL, NOT_FOUND
    }

    enum Waiting {
        FOR_CONFIRMATION, FOR_APPROVAL
    }

    record Pending(
            UUID id,
            String username,
            String email,
            String passwordHash,
            @Nullable String reason,
            Instant createdAt,
            @Nullable Instant confirmedAt) {

        boolean confirmed() {
            return confirmedAt != null;
        }

        /**
         * Leaves out the password's hash, which nothing outside this module needs.
         */
        PendingAccount forAdmins() {
            return new PendingAccount(id, username, email, reason, createdAt);
        }

        @Override
        public String toString() {
            return "Pending[id=" + id + ", username=" + username + "]";
        }
    }
}
