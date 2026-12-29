package dev.biribiri.elysium.actor.internal;

import dev.biribiri.elysium.actor.DailyCounts;
import dev.biribiri.elysium.actor.DayRange;
import dev.biribiri.elysium.actor.ServerAccounts;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Counts accounts by when they were created, leaving out deleted ones.
 */
@Repository
public class AccountCountRepository {

    private final JdbcClient jdbc;

    AccountCountRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public DailyCounts countLocalCreated(DayRange range) {
        return jdbc.sql(DailyCounts.sql("count(*)", """
                        SELECT %s AS day FROM local_account
                        JOIN actor ON actor.id = local_account.actor_id
                        WHERE actor.deleted_at IS NULL AND %s
                        """.formatted(DayRange.dayOf("local_account.created_at"),
                        DayRange.within("local_account.created_at"))))
                .param("start", range.start())
                .param("end", range.end())
                .query(DailyCounts.EXTRACTOR);
    }

    public DailyCounts countOnServer(ServerAccounts server, DayRange range) {
        return jdbc.sql(DailyCounts.sql("count(*)", "SELECT " + DayRange.dayOf("actor.created_at")
                        + " AS day FROM actor WHERE actor.deleted_at IS NULL AND " + server.matches("actor")))
                .param("domain", server.domain())
                .param("start", range.start())
                .param("end", range.end())
                .query(DailyCounts.EXTRACTOR);
    }
}
