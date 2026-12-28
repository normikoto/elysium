package dev.biribiri.elysium.actor.internal;

import dev.biribiri.elysium.actor.ActorSql;
import dev.biribiri.elysium.actor.DailyCounts;
import dev.biribiri.elysium.actor.DayRange;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The days on which each local account used the server, which the counts of active users come from.
 */
@Repository
public class AccountUseRepository {

    private final JdbcClient jdbc;

    AccountUseRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Skips an account deleted since the request was authenticated. Its {@code local_account} row outlives the deletion
     * for a while, so without checking the actor a day could be written after the account's cleanup had removed the
     * others, and be kept until it expired.
     */
    public void insert(UUID actorId, LocalDate day) {
        jdbc.sql("""
                        INSERT INTO account_use_day (actor_id, day)
                        SELECT local_account.actor_id, :day FROM local_account
                        JOIN actor ON actor.id = local_account.actor_id
                        WHERE local_account.actor_id = :actorId AND actor.deleted_at IS NULL
                        ON CONFLICT DO NOTHING
                        """)
                .param("actorId", actorId)
                .param("day", day)
                .update();
    }

    public long countAccountsSince(LocalDate since) {
        return jdbc.sql("""
                        SELECT count(DISTINCT u.actor_id) FROM account_use_day u
                        JOIN actor ON actor.id = u.actor_id
                        WHERE u.day >= :since AND\s""" + ActorSql.active("actor"))
                .param("since", since)
                .query(Long.class)
                .single();
    }

    /**
     * @return the number of accounts that used the server in each week, keyed by the Monday it starts on
     */
    public Map<LocalDate, Long> countAccountsByWeek(LocalDate since) {
        var weeks = new HashMap<LocalDate, Long>();
        // A date on its own is truncated as a timestamptz, in the connection's time zone, rather than as the UTC day it is.
        jdbc.sql("""
                        SELECT date_trunc('week', u.day::timestamp)::date AS week, count(DISTINCT u.actor_id) AS accounts
                        FROM account_use_day u
                        JOIN actor ON actor.id = u.actor_id
                        WHERE u.day >= :since AND %s
                        GROUP BY week
                        """.formatted(ActorSql.active("actor")))
                .param("since", since)
                .query(rs -> {
                    weeks.put(rs.getObject("week", LocalDate.class), rs.getLong("accounts"));
                });
        return weeks;
    }

    /**
     * @param since leaves out earlier days, of which only some accounts' last is kept
     */
    public DailyCounts countAccountsByDay(DayRange range, LocalDate since) {
        return jdbc.sql(DailyCounts.sql("count(DISTINCT x.actor_id)", """
                        SELECT u.day, u.actor_id FROM account_use_day u
                        JOIN actor ON actor.id = u.actor_id
                        WHERE u.day BETWEEN greatest(CAST(:from AS date), CAST(:since AS date)) AND :to AND\s"""
                        + ActorSql.active("actor")))
                .param("from", range.from())
                .param("to", range.to())
                .param("since", since)
                .query(DailyCounts.EXTRACTOR);
    }

    /**
     * Groups the accounts created in the range by the day, or month, they were created in and were last used in.
     *
     * @param unit {@code day} or {@code month}
     */
    public List<LastUse> countAccountsByLastUse(DayRange range, String unit) {
        // A date on its own is truncated as a timestamptz, in the connection's time zone, rather than as the UTC day it is.
        return jdbc.sql("""
                        SELECT date_trunc(:unit, local_account.created_at AT TIME ZONE 'UTC')::date AS created,
                               date_trunc(:unit, u.last::timestamp)::date AS last_used, count(*) AS accounts
                        FROM local_account
                        JOIN actor ON actor.id = local_account.actor_id
                        LEFT JOIN LATERAL (SELECT max(day) AS last FROM account_use_day
                                           WHERE actor_id = local_account.actor_id) u ON true
                        WHERE actor.deleted_at IS NULL
                        AND local_account.created_at >= :start AND local_account.created_at < :end
                        GROUP BY 1, 2
                        """)
                .param("unit", unit)
                .param("start", range.start())
                .param("end", range.end())
                .query((rs, _) -> new LastUse(rs.getObject("created", LocalDate.class),
                        rs.getObject("last_used", LocalDate.class), rs.getLong("accounts")))
                .list();
    }

    /**
     * @param created  the first day of the period the accounts were created in
     * @param lastUsed the first day of the period they were last used in, or null if they never were
     */
    public record LastUse(LocalDate created, @Nullable LocalDate lastUsed, long accounts) {
    }

    /**
     * Keeps each account's last day, however old it is, since retention counts an account up to its last use.
     */
    public void deleteBefore(LocalDate day) {
        jdbc.sql("""
                        DELETE FROM account_use_day u WHERE u.day < :day
                        AND EXISTS (SELECT 1 FROM account_use_day later
                                    WHERE later.actor_id = u.actor_id AND later.day > u.day)
                        """)
                .param("day", day)
                .update();
    }

    public void deleteForActor(UUID actorId) {
        jdbc.sql("DELETE FROM account_use_day WHERE actor_id = :actorId").param("actorId", actorId).update();
    }
}
