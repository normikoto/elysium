package dev.biribiri.elysium.auth;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/**
 * Whether local accounts show their role as a badge on their profile. Each user chooses it, and it's off until they do.
 * Regular users have no badge, so the choice is kept for anyone and shows a badge only while the account has another
 * role.
 */
public interface RoleBadges {

    /**
     * @return the roles of those of these accounts that have a badge and have chosen to show it
     */
    Map<UUID, Role> shownAmong(Collection<UUID> accountIds);

    /**
     * @return what the user chose, whatever their role is, or false for an account without a password
     */
    boolean showsRole(UUID accountId);

    /**
     * Does nothing for an account without a password, which is where the role is stored.
     */
    void setShowsRole(UUID accountId, boolean show);
}
