package dev.biribiri.elysium.auth;

import java.util.Collection;
import java.util.Set;
import java.util.UUID;

/**
 * Whether local accounts show their role as a badge on their profile. Each user chooses it, and it's off until they do.
 * Only the admin role has a badge, since every other account is a regular user, so the choice is kept for anyone and
 * shows a badge only while the account is an admin.
 */
public interface RoleBadges {

    /**
     * @return the admins among these accounts that have chosen to show it
     */
    Set<UUID> shownAmong(Collection<UUID> accountIds);

    /**
     * @return what the user chose, whatever their role is, or false for an account without a password
     */
    boolean showsRole(UUID accountId);

    /**
     * Does nothing for an account without a password, which is where the role is stored.
     */
    void setShowsRole(UUID accountId, boolean show);
}
