package dev.biribiri.elysium.auth;

import dev.biribiri.elysium.actor.IdPage;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Lists accounts and pending sign-ups for admins. Only this module knows roles, email addresses, and disabled logins, which
 * the filters need. Checking that whoever asked is an admin is up to the caller.
 */
public interface AdminAccountSearch {

    /**
     * Lists accounts, ordered by their IDs, which are random, so that the order is only something stable to page through.
     * Lists nothing for {@link AdminAccountFilter.Status#PENDING}.
     *
     * @return the accounts' IDs, in the page's order
     */
    List<UUID> accounts(AdminAccountFilter filter, IdPage page);

    /**
     * Lists sign-ups waiting for approval, ordered by ID as {@link #accounts} is. They're local and never admins, so a
     * filter for remote accounts, admins, or a domain finds none. Lists nothing for any other status.
     */
    List<PendingAccount> pending(AdminAccountFilter filter, IdPage page);

    /**
     * @return the sign-up with this ID, if it waits for approval
     */
    Optional<PendingAccount> pending(UUID id);
}
