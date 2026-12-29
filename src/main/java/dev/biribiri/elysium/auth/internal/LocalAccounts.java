package dev.biribiri.elysium.auth.internal;

import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.actor.ActorSql;
import dev.biribiri.elysium.auth.Permission;
import dev.biribiri.elysium.auth.Role;
import dev.biribiri.elysium.auth.RoleSql;
import dev.biribiri.elysium.auth.Staff;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.lang.Contract;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Passwords and roles for local actors.
 */
@Service
class LocalAccounts implements UserDetailsService, Staff {

    static final int MIN_PASSWORD_LENGTH = 8;
    static final int MAX_PASSWORD_LENGTH = 128;

    /**
     * Identifies the advisory lock that's held while deciding whether a new account is the first, and whether a username or
     * email address is free. A username has to be free of both accounts and {@link SignUps pending sign-ups}, which are in
     * different tables, so no unique index can decide that. PostgreSQL's advisory locks are shared by the whole database, so
     * this is just an arbitrary number that nothing else uses.
     */
    private static final long ACCOUNT_CREATION_LOCK = 7_391_046_215L;

    /**
     * Identifies the advisory lock that's held while deciding whether an account can be suspended or deleted, so that two
     * accounts that can manage roles can't each remove the other.
     */
    private static final long LAST_ROLE_MANAGER_LOCK = 7_391_046_216L;

    /**
     * Follows a {@code removed} query that returns the IDs of removed pending sign-ups. An app that signed someone up holds a
     * token for the account the sign-up would have become, and tokens have no foreign key to anything. Left behind, a
     * removed sign-up's token would only ever be refused, but it would stay listed among the authorizations forever.
     */
    static final String REMOVE_SIGN_UP_TOKENS = """
            DELETE FROM oauth2_authorization WHERE principal_name IN (SELECT id::text FROM removed)
            """;

    /**
     * Accounts that aren't suspended, disabled, or deleted, which are the ones that can use their role.
     */
    private static final String ACTIVE = """
            account_credential c
            JOIN actor a ON a.id = c.actor_id
            WHERE c.disabled_at IS NULL AND %s
            """.formatted(ActorSql.active("a"));

    private final ActorService actors;
    private final JdbcClient jdbc;
    private final PasswordEncoder passwordEncoder;
    private final TransactionTemplate transaction;

    LocalAccounts(
            ActorService actors, JdbcClient jdbc, PasswordEncoder passwordEncoder, TransactionTemplate transaction) {
        this.actors = actors;
        this.jdbc = jdbc;
        this.passwordEncoder = passwordEncoder;
        this.transaction = transaction;
    }

    @Contract("null -> false")
    static boolean isValidPassword(@Nullable String password) {
        return password != null
                && password.length() >= MIN_PASSWORD_LENGTH
                && password.length() <= MAX_PASSWORD_LENGTH;
    }

    /**
     * Loads a user by the username they typed. The returned user's name is the actor ID, because that's what tokens
     * are recorded against. It has to be Spring's own {@link User} class, because Spring only deserializes an
     * allowlist of types when it reads an authorization back from the database.
     */
    @Override
    public UserDetails loadUserByUsername(String username) {
        return actors.findLocalByUsername(username)
                .flatMap(actor -> credential(actor.id()).map(credential -> User.withUsername(actor.id().toString())
                        .password(credential.passwordHash())
                        .roles(credential.role() == Role.USER ? new String[]{"USER"}
                                : new String[]{"USER", credential.role().name()})
                        .disabled(credential.disabled())
                        .build()))
                .orElseThrow(() -> new UsernameNotFoundException("No local account with that username"));
    }

    /**
     * Creates a new account for someone using the sign-up page.
     *
     * @return whether it was created, which it won't be if the username is taken
     * @throws FirstAccountRefusedException if no other account exists yet, in which case nothing is created
     */
    boolean signUp(String username, String password) {
        return create(UUID.randomUUID(), username, hash(password), null, null, false, () -> {
        }).isPresent();
    }

    /**
     * Creates a new account on behalf of the server's operator. The server's first account becomes an admin.
     *
     * @return the new account's role, or empty if the username is taken
     */
    Optional<Role> createAccount(String username, @Nullable String password) {
        return create(UUID.randomUUID(), username, hash(password), null, null, true, () -> {
        });
    }

    /**
     * Whether nobody has an account yet, so that the sign-up page would refuse to create one. This is only for turning
     * people away early. It's the check made while creating an account that counts, since this can be out of date by the
     * time an account is created.
     */
    boolean hasNoAccounts() {
        return !actors.hasLocalAccounts();
    }

    /**
     * An account's role right now. Access checks have to use this, rather than the authorities of a login session or a
     * stored authorization. Those are copies from when they were created, and a session's copy is serialized, so a command
     * can't update it when the role changes.
     */
    @Override
    public Role roleOf(UUID actorId) {
        return jdbc.sql("SELECT role FROM account_credential WHERE actor_id = :actorId")
                .param("actorId", actorId)
                .query((rs, rowNum) -> Role.valueOf(rs.getString("role")))
                .optional()
                .orElse(Role.USER);
    }

    /**
     * Changes an account's role. If that changes anything, this also revokes the account's applications that have admin
     * scopes: their tokens, pending authorization codes, and the consent that would let them get new codes without
     * asking. What those scopes do depends on the role, so without this, removing the role and later giving it back would
     * restore old tokens, and a token approved by a moderator would gain an admin's powers. Giving a role for the first
     * time would also bring to life any admin scopes that the account approved as a regular user.
     *
     * @return what happened, or empty if the account has no password, which is where its role is stored
     */
    Optional<RoleChange> setRole(UUID actorId, Role role) {
        return transaction.execute(status -> {
            // In the same order as AccountModeration takes these locks, so that neither waits for the other in a circle.
            // Holding it also makes roleManagersRemain still true when this commits.
            lockRoleManagers();
            if (credential(actorId).isEmpty()) {
                return Optional.empty();
            }
            var changed = jdbc.sql("""
                            UPDATE account_credential
                            SET role = :role, updated_at = now()
                            WHERE actor_id = :actorId AND role <> :role
                            """)
                    .param("actorId", actorId)
                    .param("role", role.name())
                    .update() > 0;
            var revoked = changed && revokeAdminGrants(actorId);
            var roleManagersRemain = jdbc.sql("SELECT EXISTS (SELECT 1 FROM " + activeWithSql(Permission.MANAGE_ROLES) + ")")
                    .query(Boolean.class)
                    .single();
            return Optional.of(new RoleChange(changed, revoked, roleManagersRemain));
        });
    }

    private boolean revokeAdminGrants(UUID actorId) {
        // Matches Pleroma's bare admin scope as well as admin:*. No other scope contains the word.
        var authorizations = jdbc.sql("""
                        DELETE FROM oauth2_authorization
                        WHERE principal_name = :principalName
                          AND (authorized_scopes LIKE '%admin%' OR access_token_scopes LIKE '%admin%')
                        """)
                .param("principalName", actorId.toString())
                .update();
        var consents = jdbc.sql("""
                        DELETE FROM oauth2_authorization_consent
                        WHERE principal_name = :principalName AND authorities LIKE '%admin%'
                        """)
                .param("principalName", actorId.toString())
                .update();
        return authorizations + consents > 0;
    }

    /**
     * Checks and hashes a password for {@link #create}. Hashing is slow, so this mustn't be called inside a transaction.
     *
     * @throws IllegalArgumentException     if the password isn't valid
     * @throws PasswordHashingBusyException if too many passwords are being hashed already
     */
    String hash(@Nullable String password) {
        return passwordEncoder.encode(requireValidPassword(password));
    }

    /**
     * Creates an account.
     *
     * @param actorId       the new account's ID, which a token may already have been issued for: see {@link SignUpTokens}
     * @param passwordHash  from {@link #hash}
     * @param email         a confirmed address, or null
     * @param applicationId the registered client that signed them up, or null if none did or it's been removed since
     * @param inTransaction runs in the same transaction, once the lock is held and before the username and email address are
     *                      checked, so that whatever it changes is undone if the account isn't created. If it throws, nothing is
     *                      created.
     * @return the new account's role, or empty if the username or email address is taken
     * @throws FirstAccountRefusedException if no other account exists yet and {@code mayBeFirst} is false
     */
    Optional<Role> create(
            UUID actorId,
            String username,
            String passwordHash,
            @Nullable String email,
            @Nullable String applicationId,
            boolean mayBeFirst,
            Runnable inTransaction) {
        var role = new AtomicReference<Role>();
        try {
            var created = actors.createLocalIfAbsent(actorId, username, actor -> {
                // It's not a table lock because this transaction has already written to the actor table, so two of them
                // upgrading their locks could deadlock.
                lockAccountCreation();
                removeExpiredSignUps();
                inTransaction.run();
                if (isUsernamePending(username) || (email != null && isEmailTaken(email))) {
                    throw new TakenException();
                }
                // This includes the account being created. It also includes suspended accounts, since one of those isn't
                // a reason to make a stranger an admin.
                var first = actors.countExistingLocal() == 1;
                if (first && !mayBeFirst) {
                    throw new FirstAccountRefusedException();
                }
                role.set(first ? Role.ADMIN : Role.USER);
                insertCredential(actor.id(), passwordHash, role.get(), email, applicationId);
            });
            return created.map(actor -> role.get());
        } catch (TakenException e) {
            return Optional.empty();
        }
    }

    /**
     * Makes other transactions wait here until this one ends, before they decide whether an account can be created: see
     * {@link #ACCOUNT_CREATION_LOCK}. Each transaction can only see the others' accounts once they've committed, so only one
     * at a time can decide. This has to be a separate statement from the checks, so that they see whatever was committed
     * while waiting.
     */
    void lockAccountCreation() {
        jdbc.sql("SELECT pg_advisory_xact_lock(:key)").param("key", ACCOUNT_CREATION_LOCK).query(rs -> {
        });
    }

    /**
     * Frees the usernames and addresses of sign-ups whose links have expired, and the addresses that accounts gave
     * and never confirmed in time: see {@link EmailConfirmations}. Callers that then check those hold
     * {@link #lockAccountCreation}, so that the answer is current. {@link SignUpCleanupTask} doesn't need it, since removing
     * expired sign-ups can only free a name, never take one. Tokens that apps were given for them go too: see
     * {@link #REMOVE_SIGN_UP_TOKENS}.
     */
    void removeExpiredSignUps() {
        var cutoff = Instant.now().minus(SignUps.CONFIRMATION_EXPIRY).atOffset(ZoneOffset.UTC);
        jdbc.sql("""
                        WITH removed AS (
                            DELETE FROM pending_sign_up WHERE verified_at IS NULL AND created_at <= :cutoff RETURNING id
                        )
                        """ + REMOVE_SIGN_UP_TOKENS)
                .param("cutoff", cutoff)
                .update();
        jdbc.sql("DELETE FROM unconfirmed_email WHERE created_at <= :cutoff").param("cutoff", cutoff).update();
    }

    /**
     * Whether an account, a pending sign-up, or an account's unconfirmed address has this email address. Only
     * {@link #lockAccountCreation} keeps the answer true until the transaction ends.
     */
    boolean isEmailTaken(String email) {
        return jdbc.sql("""
                        SELECT EXISTS (SELECT 1 FROM account_credential WHERE lower(email) = lower(:email))
                            OR EXISTS (SELECT 1 FROM pending_sign_up WHERE lower(email) = lower(:email))
                            OR EXISTS (SELECT 1 FROM unconfirmed_email WHERE lower(email) = lower(:email))
                        """)
                .param("email", email)
                .query(Boolean.class)
                .single();
    }

    /**
     * Whether a pending sign-up has this username. Suspended and deleted accounts keep theirs too, which the actor table
     * decides.
     */
    boolean isUsernamePending(String username) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM pending_sign_up WHERE lower(username) = lower(:username))")
                .param("username", username)
                .query(Boolean.class)
                .single();
    }

    /**
     * Thrown inside the transaction, to undo creating the actor.
     */
    private static final class TakenException extends RuntimeException {

        TakenException() {
            super(null, null, false, false);
        }
    }

    /**
     * Sets an actor's password, replacing any existing one, ends its login sessions, and revokes its applications' access: their
     * tokens, pending authorization codes, and the consent that would let them get new codes without asking.
     */
    void resetPassword(UUID actorId, @Nullable String password) {
        // Hashing is slow, so it happens before the transaction takes a database connection.
        var hash = hash(password);
        transaction.executeWithoutResult(status -> replacePassword(actorId, hash));
    }

    /**
     * Does what {@link #resetPassword} does, in the caller's transaction, with a hash from {@link #hash}.
     */
    void replacePassword(UUID actorId, String passwordHash) {
        jdbc.sql("""
                        INSERT INTO account_credential (actor_id, password_hash)
                        VALUES (:actorId, :hash)
                        ON CONFLICT (actor_id) DO UPDATE
                        SET password_hash = EXCLUDED.password_hash, updated_at = now()
                        """)
                .param("actorId", actorId)
                .param("hash", passwordHash)
                .update();
        endSessions(actorId);
        revokeGrants(actorId);
        cancelRecoveryLinks(actorId);
    }

    private void cancelRecoveryLinks(UUID actorId) {
        removePasswordResets(actorId);
        // Someone who knew the old password may have asked to send resets to their own address.
        jdbc.sql("DELETE FROM unconfirmed_email WHERE actor_id = :id").param("id", actorId).update();
    }

    /**
     * Stops the account's emailed password reset link from working once its password has changed, since whoever can read
     * that mailbox may be who the change was meant to keep out.
     */
    void removePasswordResets(UUID actorId) {
        jdbc.sql("DELETE FROM password_reset WHERE actor_id = :actorId").param("actorId", actorId).update();
    }

    /**
     * Replaces the password of someone who's logged in, ends their login sessions, and revokes their applications' access, as
     * {@link #resetPassword} does, since the old password may be how someone else got in. The browser that asked has to start a
     * new session with the generation this returns.
     *
     * <p>The session asking has to belong to the account's current generation, compared in the same statement, since the new
     * session takes over whatever generation comes next. Otherwise a password reset or suspension that commits just before this
     * would end the session, and this would give it a new one anyway.
     *
     * @param loginGeneration the generation of the session asking: see {@link LoginGenerationFilter}
     * @return the account's new generation, or empty if the session's generation has ended
     * @throws IllegalArgumentException     if the password isn't valid
     * @throws PasswordHashingBusyException if too many passwords are being hashed already
     */
    Optional<Long> changePassword(UUID actorId, @Nullable String password, long loginGeneration) {
        var hash = passwordEncoder.encode(requireValidPassword(password));
        return transaction.execute(status -> {
            var changed = jdbc.sql("""
                            UPDATE account_credential
                            SET password_hash = :hash, updated_at = now()
                            WHERE actor_id = :actorId AND login_generation = :generation
                            """)
                    .param("actorId", actorId)
                    .param("hash", hash)
                    .param("generation", loginGeneration)
                    .update() > 0;
            if (!changed) {
                return Optional.<Long>empty();
            }
            var generation = endSessions(actorId);
            revokeGrants(actorId);
            cancelRecoveryLinks(actorId);
            return generation;
        });
    }

    /**
     * Logs an account out of every browser, in the caller's transaction, including any login that's in progress, which is why this
     * also moves on its generation: see {@link LoginGenerationFilter}. A session's principal name is the actor ID: see
     * {@link #loadUserByUsername}. Attributes go with it through the foreign key.
     *
     * @return the account's new generation, which a session started afterward in the same transaction belongs to, or empty if it
     * has no password
     */
    Optional<Long> endSessions(UUID actorId) {
        var generation = jdbc.sql("""
                        UPDATE account_credential SET login_generation = login_generation + 1 WHERE actor_id = :actorId
                        RETURNING login_generation
                        """)
                .param("actorId", actorId)
                .query(Long.class)
                .optional();
        jdbc.sql("DELETE FROM spring_session WHERE principal_name = :principalName")
                .param("principalName", actorId.toString())
                .update();
        return generation;
    }

    /**
     * @return the generation that a login by this username would belong to, if the account can log in
     * @see LoginGenerationFilter
     */
    Optional<Long> loginGeneration(String username) {
        return actors.findLocalByUsername(username).flatMap(actor -> loginGeneration(actor.id()));
    }

    /**
     * @return how many times this account's sessions have been ended, if it has a password
     * @see LoginGenerationFilter
     */
    Optional<Long> loginGeneration(UUID actorId) {
        return jdbc.sql("SELECT login_generation FROM account_credential WHERE actor_id = :actorId")
                .param("actorId", actorId)
                .query(Long.class)
                .optional();
    }

    private void revokeGrants(UUID actorId) {
        jdbc.sql("DELETE FROM oauth2_authorization WHERE principal_name = :principalName")
                .param("principalName", actorId.toString())
                .update();
        jdbc.sql("DELETE FROM oauth2_authorization_consent WHERE principal_name = :principalName")
                .param("principalName", actorId.toString())
                .update();
    }

    /**
     * Removes an account's password, role, login sessions, and everything its applications have, in the caller's transaction. The signing
     * key stays, because an account's last activities still have to be signed.
     */
    void removeCredentials(UUID actorId) {
        jdbc.sql("DELETE FROM account_credential WHERE actor_id = :actorId").param("actorId", actorId).update();
        endSessions(actorId);
        revokeGrants(actorId);
    }

    /**
     * Reads these accounts' roles and locks them until the caller's transaction ends, so that a role can't change between
     * deciding what an account may do and doing it. An account's role changes by updating its row, which waits for this.
     * The rows are locked in one order, so that two transactions locking the same accounts can't each wait for the other.
     *
     * @return the role of each of these accounts that has a password, which is where roles are stored
     */
    Map<UUID, Role> lockRoles(Collection<UUID> actorIds) {
        var roles = new HashMap<UUID, Role>();
        jdbc.sql("""
                        SELECT actor_id, role FROM account_credential
                        WHERE actor_id IN (:ids)
                        ORDER BY actor_id
                        FOR UPDATE
                        """)
                .param("ids", Set.copyOf(actorIds))
                .query((rs, rowNum) -> roles.put(rs.getObject("actor_id", UUID.class), Role.valueOf(rs.getString("role"))))
                .list();
        return roles;
    }

    /**
     * Makes other transactions wait here until this one ends, before they decide with {@link #isLastRoleManager}. This has
     * to be a separate statement from that one, so that it sees whatever was committed while waiting.
     */
    void lockRoleManagers() {
        jdbc.sql("SELECT pg_advisory_xact_lock(:key)").param("key", LAST_ROLE_MANAGER_LOCK).query(rs -> {
        });
    }

    /**
     * Whether an account is the only active one that can manage roles, so that nobody could give the permission back
     * without it, other than with a command.
     */
    boolean isLastRoleManager(UUID actorId) {
        var managers = jdbc.sql("SELECT c.actor_id FROM " + activeWithSql(Permission.MANAGE_ROLES)).query(UUID.class).list();
        return managers.size() == 1 && managers.contains(actorId);
    }

    /**
     * @return the accounts that have a permission and aren't suspended, disabled, or deleted
     */
    Set<UUID> activeWith(Permission permission) {
        return Set.copyOf(jdbc.sql("SELECT c.actor_id FROM " + activeWithSql(permission)).query(UUID.class).list());
    }

    private static String activeWithSql(Permission permission) {
        return ACTIVE + " AND " + RoleSql.can("c", permission);
    }

    /**
     * Stops or allows logins to an account, in the caller's transaction. Stopping them also ends its sessions, and a login
     * that's partway through: see {@link LoginGenerationFilter}. Its tokens are refused while it's disabled, rather than
     * revoked, so that its apps work again once it's enabled, as on Mastodon.
     *
     * @return whether that changed anything, which it doesn't for an account that's already set this way or has no password
     */
    boolean setDisabled(UUID actorId, boolean disabled) {
        var changed = jdbc.sql("""
                        UPDATE account_credential SET disabled_at = CASE WHEN :disabled THEN now() END
                        WHERE actor_id = :actorId AND (disabled_at IS NOT NULL) <> :disabled
                        """)
                .param("actorId", actorId)
                .param("disabled", disabled)
                .update() > 0;
        if (changed && disabled) {
            endSessions(actorId);
        }
        return changed;
    }

    /**
     * @return those of these accounts whose logins an admin has disabled
     */
    Set<UUID> disabledAmong(Collection<UUID> actorIds) {
        if (actorIds.isEmpty()) {
            return Set.of();
        }
        return Set.copyOf(jdbc.sql(
                        "SELECT actor_id FROM account_credential WHERE disabled_at IS NOT NULL AND actor_id IN (:ids)")
                .param("ids", actorIds)
                .query(UUID.class)
                .list());
    }

    /**
     * What a token's account may do, read together because every request with a user token needs both.
     *
     * @return empty for an account without credentials
     */
    Optional<TokenAccess> tokenAccess(UUID actorId) {
        return jdbc.sql("SELECT role, disabled_at FROM account_credential WHERE actor_id = :actorId")
                .param("actorId", actorId)
                .query((rs, rowNum) -> new TokenAccess(
                        Role.valueOf(rs.getString("role")), rs.getObject("disabled_at") != null))
                .optional();
    }

    /**
     * @param role     the account's role
     * @param disabled whether its logins are disabled
     */
    record TokenAccess(Role role, boolean disabled) {
    }

    /**
     * @return the roles of those of these accounts that have one other than {@link Role#USER}
     */
    Map<UUID, Role> rolesAmong(Collection<UUID> actorIds) {
        if (actorIds.isEmpty()) {
            return Map.of();
        }
        var roles = new HashMap<UUID, Role>();
        jdbc.sql("SELECT actor_id, role FROM account_credential WHERE role <> 'USER' AND actor_id IN (:ids)")
                .param("ids", actorIds)
                .query((rs, rowNum) -> roles.put(rs.getObject("actor_id", UUID.class), Role.valueOf(rs.getString("role"))))
                .list();
        return Map.copyOf(roles);
    }

    /**
     * Checks an account's password. This is slow, so it mustn't be called inside a transaction.
     *
     * @throws PasswordHashingBusyException if too many passwords are being checked already
     */
    boolean passwordMatches(UUID actorId, @Nullable String password) {
        return password != null && credential(actorId)
                .filter(found -> passwordEncoder.matches(password, found.passwordHash()))
                .isPresent();
    }

    /**
     * Looks the application up as it's saved, since it can be removed while a sign-up waits, which shouldn't stop the
     * account from being created.
     */
    private void insertCredential(
            UUID actorId, String hash, Role role, @Nullable String email, @Nullable String applicationId) {
        jdbc.sql("""
                        INSERT INTO account_credential (actor_id, password_hash, role, email, application_id)
                        VALUES (:actorId, :hash, :role, :email,
                                (SELECT c.id FROM oauth2_registered_client c WHERE c.id = :applicationId))
                        """)
                .param("actorId", actorId)
                .param("hash", hash)
                .param("role", role.name())
                .param("email", email)
                .param("applicationId", applicationId)
                .update();
    }

    /**
     * @return which of these accounts have an email address, and what it is
     */
    Map<UUID, String> emailsOf(Collection<UUID> actorIds) {
        if (actorIds.isEmpty()) {
            return Map.of();
        }
        var emails = new HashMap<UUID, String>();
        jdbc.sql("SELECT actor_id, email FROM account_credential WHERE email IS NOT NULL AND actor_id IN (:ids)")
                .param("ids", actorIds)
                .query((rs, rowNum) -> emails.put(rs.getObject("actor_id", UUID.class), rs.getString("email")))
                .list();
        return emails;
    }

    /**
     * @return the confirmed address of each suspended account that has one
     */
    Map<UUID, String> emailsOfSuspended() {
        var emails = new HashMap<UUID, String>();
        jdbc.sql("""
                        SELECT credential.actor_id, credential.email
                        FROM account_credential credential JOIN actor ON actor.id = credential.actor_id
                        WHERE credential.email IS NOT NULL AND actor.suspended_at IS NOT NULL AND actor.deleted_at IS NULL
                        """)
                .query((rs, rowNum) -> emails.put(rs.getObject("actor_id", UUID.class), rs.getString("email")))
                .list();
        return emails;
    }

    private Optional<Credential> credential(UUID actorId) {
        return jdbc.sql("SELECT password_hash, role, disabled_at FROM account_credential WHERE actor_id = :actorId")
                .param("actorId", actorId)
                .query((rs, rowNum) -> new Credential(
                        rs.getString("password_hash"),
                        Role.valueOf(rs.getString("role")),
                        rs.getObject("disabled_at") != null))
                .optional();
    }

    private static String requireValidPassword(@Nullable String password) {
        if (!isValidPassword(password)) {
            throw new IllegalArgumentException("Passwords must be %d to %d characters"
                    .formatted(MIN_PASSWORD_LENGTH, MAX_PASSWORD_LENGTH));
        }
        return password;
    }

    private record Credential(String passwordHash, Role role, boolean disabled) {
    }

    /**
     * The result of setting an account's role.
     *
     * @param changed      whether the account had a different role before
     * @param revokedApps  whether any of the account's applications lost their access
     * @param roleManagersRemain whether any active account can still manage roles
     */
    record RoleChange(boolean changed, boolean revokedApps, boolean roleManagersRemain) {
    }
}
