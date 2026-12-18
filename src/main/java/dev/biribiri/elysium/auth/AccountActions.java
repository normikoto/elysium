package dev.biribiri.elysium.auth;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Suspends, limits, disables, and deletes accounts, and approves sign-ups, for admins and commands. This decides who's allowed, apart from checking that
 * whoever asked is an admin, which is up to the caller.
 */
public interface AccountActions {

    /**
     * Suspends a local or remote account, which keeps what's stored about it so that this can be undone. Doing this to an
     * account that's already suspended changes nothing.
     *
     * @param actingAdmin who's asking, or empty for a command, which has nobody to protect from themselves
     * @return whether the account exists
     * @throws AccountActionRefusedException if it would suspend who's asking, or the server's last admin
     */
    boolean suspend(UUID accountId, Optional<UUID> actingAdmin);

    /**
     * Ends an account's suspension.
     *
     * @return whether the account exists
     * @throws AccountActionRefusedException if the account isn't suspended
     */
    boolean unsuspend(UUID accountId);

    /**
     * Starts or stops an admin's limit on a local or remote account, which hides it from whoever doesn't follow it and makes
     * its follows wait for approval. Doing this to an account that's already set this way changes nothing, and a limit on
     * its server isn't affected.
     *
     * @return whether the account exists
     */
    boolean setLimited(UUID accountId, boolean limited);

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
     */
    boolean setSensitized(UUID accountId, boolean sensitized);

    /**
     * @return those of these accounts whose media an admin has marked sensitive
     */
    Set<UUID> sensitizedAmong(Collection<UUID> accountIds);

    /**
     * Stops or allows logins to a local account, which otherwise stays as it is: public, and on other servers. Disabling it
     * ends its sessions, and its tokens are refused until it's enabled again. Doing this to an account that's already set
     * this way changes nothing.
     *
     * @param actingAdmin who's asking, or empty for a command, which has nobody to protect from themselves
     * @return whether the account exists
     * @throws AccountActionRefusedException if the account is remote, or disabling it would lock out who's asking, or the
     *                                       server's last admin
     */
    boolean setDisabled(UUID accountId, boolean disabled, Optional<UUID> actingAdmin);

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
     * @param actingAdmin who's asking, or empty for a command, which has nobody to protect from themselves
     * @return whether the account exists
     * @throws AccountActionRefusedException if the account is remote, or it would delete who's asking, or the server's last
     *                                       admin
     */
    boolean delete(UUID accountId, Optional<UUID> actingAdmin);

    /**
     * @return which of these accounts have the admin role
     */
    Set<UUID> adminsAmong(Collection<UUID> accountIds);

    /**
     * @return the admins whose accounts are active, who are the ones to tell about something that needs an admin
     */
    Set<UUID> activeAdmins();

    /**
     * @return the confirmed email addresses of those of these accounts that have one. Accounts made from the command
     * line have none, and accounts that signed up with an invite only have one if they gave and confirmed it.
     */
    Map<UUID, String> emailsOf(Collection<UUID> accountIds);
}
