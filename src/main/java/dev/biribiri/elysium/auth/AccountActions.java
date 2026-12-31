package dev.biribiri.elysium.auth;

import dev.biribiri.elysium.moderation.InvalidWarningException;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Suspends, limits, disables, and deletes accounts, and approves sign-ups, for staff and commands. This decides which
 * accounts can be acted on, by rank and so that the server keeps an admin. Checking that whoever
 * asked has the {@link Permission} for the action is up to the caller.
 *
 * <p>Each action that takes an {@code actingAccount} refuses to act on a local account whose role isn't outranked by the
 * acting account's: see {@link Role#outranks}. It's empty for a command, which has nobody to protect from themselves and
 * no rank to check.
 */
public interface AccountActions {

    /**
     * Does something to an account, records why as a warning if it's local, and resolves the report it came of, all or
     * nothing. A remote account isn't warned, since there's nobody here to tell. Doing what's already been done still adds
     * a warning.
     *
     * @return whether the account exists
     * @throws AccountActionRefusedException if the action itself would be refused, or it's only a warning, and the account
     *                                       is remote, the one asking, or one they don't outrank
     * @throws InvalidWarningException       if the text can't be used, or the report is gone or about another account
     */
    boolean act(UUID accountId, StaffAction action, Optional<UUID> actingAccount);

    /**
     * Suspends a local or remote account, which keeps what's stored about it so that this can be undone. Doing this to an
     * account that's already suspended changes nothing.
     *
     * @return whether the account exists
     * @throws AccountActionRefusedException if it would suspend who's asking, an account they don't outrank, or the
     *                                       server's last admin
     */
    boolean suspend(UUID accountId, Optional<UUID> actingAccount);

    /**
     * Ends an account's suspension.
     *
     * @return whether the account exists
     * @throws AccountActionRefusedException if the account isn't suspended, or who's asking doesn't outrank it
     */
    boolean unsuspend(UUID accountId, Optional<UUID> actingAccount);

    /**
     * Starts or stops an admin's limit on a local or remote account, which hides it from whoever doesn't follow it and makes
     * its follows wait for approval. Doing this to an account that's already set this way changes nothing, and a limit on
     * its server isn't affected.
     *
     * @return whether the account exists
     * @throws AccountActionRefusedException if who's asking doesn't outrank the account
     */
    boolean setLimited(UUID accountId, boolean limited, Optional<UUID> actingAccount);

    /**
     * @return those of these accounts that are limited, by an admin or by a limit on their server
     */
    Set<UUID> limitedAmong(Collection<UUID> accountIds);

    /**
     * Starts or stops marking a local or remote account's media as sensitive, as Mastodon's sensitized accounts. Its
     * statuses with media are marked from then on, and those it already has are left as they are. Doing this to an account
     * that's already set this way changes nothing.
     *
     * @return whether the account exists
     * @throws AccountActionRefusedException if who's asking doesn't outrank the account
     */
    boolean setSensitized(UUID accountId, boolean sensitized, Optional<UUID> actingAccount);

    /**
     * @return those of these accounts whose media an admin has marked sensitive
     */
    Set<UUID> sensitizedAmong(Collection<UUID> accountIds);

    /**
     * Stops or allows logins to a local account, which otherwise stays as it is: public, and on other servers. Disabling it
     * ends its sessions, and its tokens are refused until it's enabled again. Doing this to an account that's already set
     * this way changes nothing.
     *
     * @return whether the account exists
     * @throws AccountActionRefusedException if the account is remote, or who's asking doesn't outrank it, or disabling it
     *                                       would lock out who's asking, or the server's last admin
     */
    boolean setDisabled(UUID accountId, boolean disabled, Optional<UUID> actingAccount);

    /**
     * @return those of these accounts whose logins an admin has disabled
     */
    Set<UUID> disabledAmong(Collection<UUID> accountIds);

    /**
     * Turns a sign-up that waits for approval into an account with the same ID, and tells them by email.
     *
     * @return whether it was waiting, which it isn't if another admin answered it first
     */
    boolean approve(UUID signUpId);

    /**
     * Removes a sign-up that waits for approval, and tells them by email.
     *
     * @return whether it was waiting, which it isn't if another admin answered it first
     */
    boolean reject(UUID signUpId);

    /**
     * Permanently deletes a local account. Its username stays taken, because other servers can still know its URI.
     *
     * @return whether the account exists
     * @throws AccountActionRefusedException if the account is remote, or it would delete who's asking or an account they
     *                                       don't outrank, or the server's last admin
     */
    boolean delete(UUID accountId, Optional<UUID> actingAccount);

    /**
     * @return the roles of those of these accounts that have one other than {@link Role#USER}
     */
    Map<UUID, Role> rolesAmong(Collection<UUID> accountIds);

    /**
     * @return the active accounts that have a permission, who are the ones to tell about something that needs it
     */
    Set<UUID> activeWith(Permission permission);

    /**
     * @return the confirmed email addresses of those of these accounts that have one. Accounts made from the command
     * line have none, and accounts that signed up with an invite only have one if they gave and confirmed it.
     */
    Map<UUID, String> emailsOf(Collection<UUID> accountIds);
}
