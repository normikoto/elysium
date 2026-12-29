package dev.biribiri.elysium.actor;

import dev.biribiri.elysium.actor.internal.AccountCountRepository;
import org.springframework.stereotype.Service;

/**
 * Counts new accounts for the admin API's measures, leaving out deleted ones.
 */
@Service
public class AccountCounts {

    private final AccountCountRepository accounts;

    AccountCounts(AccountCountRepository accounts) {
        this.accounts = accounts;
    }

    /**
     * Counts the local accounts created in the range.
     */
    public DailyCounts created(DayRange range) {
        return accounts.countLocalCreated(range);
    }

    /**
     * Counts a server's accounts that are known here, by when they were first seen. The total isn't limited to the range.
     */
    public DailyCounts knownFrom(ServerAccounts server, DayRange range) {
        return accounts.countOnServer(server, range);
    }
}
