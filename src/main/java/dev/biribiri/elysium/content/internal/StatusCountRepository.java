package dev.biribiri.elysium.content.internal;

import dev.biribiri.elysium.actor.ActorSql;
import dev.biribiri.elysium.actor.DailyCounts;
import dev.biribiri.elysium.actor.DayRange;
import dev.biribiri.elysium.actor.RankedCount;
import dev.biribiri.elysium.actor.ServerAccounts;
import dev.biribiri.elysium.content.StatusCounts;
import dev.biribiri.elysium.content.StatusSql;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * Counts statuses, and what's done with them, for the admin API.
 */
@Repository
public class StatusCountRepository {

    /**
     * When a status was published decides whether it's in a range, but IDs are what's indexed. An ID is hardly ever earlier
     * than that, so one with a day to spare bounds what's read. It can be much later, since a remote status that's boosted,
     * quoted, or delivered long after it was published gets its ID when it's stored, so there's no bound at the end.
     */
    private static final Duration ID_MARGIN = Duration.ofDays(1);

    private static final String PUBLISHED = "s.id >= :firstId AND " + DayRange.within("s.published_at");

    private static final String PUBLISHED_DAY = DayRange.dayOf("s.published_at");

    /**
     * The domain people see in an account's address, or its actor's if it has no verified one.
     */
    private static final String AUTHOR_SERVER = "CASE WHEN author.is_local THEN CAST(:ownDomain AS text) ELSE coalesce("
            + "nullif(" + ActorSql.addressDomain("author") + ", ''), author.domain) END";

    /**
     * Counts the statuses that a tag's history does, so that the two agree.
     */
    private static final String TAGGED = StatusSql.FROM_ACTIVE + "JOIN status_tag t ON t.status_id = s.id WHERE t.name = :tag AND "
            + TrendsRepository.TAG_USE + " AND " + PUBLISHED;

    private static final String LANGUAGE = "coalesce(s.language, '" + StatusCounts.NO_LANGUAGE + "')";

    private final JdbcClient jdbc;

    StatusCountRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public DailyCounts countInteractions(DayRange range) {
        // Going through each local actor's statuses reads only local ones, where a range of IDs would read every remote one.
        return published(DailyCounts.sql("count(*)", """
                SELECT %s AS day FROM status_like l
                JOIN actor a ON a.id = l.actor_id
                WHERE a.is_local AND %s
                UNION ALL
                SELECT %s AS day FROM actor a
                JOIN status s ON s.actor_id = a.id
                WHERE a.is_local AND %s
                AND (s.reblog_of_id IS NOT NULL OR (s.reply AND s.in_reply_to_account_id IS DISTINCT FROM s.actor_id))
                """.formatted(DayRange.dayOf("l.activity_at"), DayRange.within("l.activity_at"), PUBLISHED_DAY, PUBLISHED)),
                range)
                .query(DailyCounts.EXTRACTOR);
    }

    public List<RankedCount> countByServer(DayRange range, String ownDomain, int limit) {
        return ranked(AUTHOR_SERVER, "FROM status s JOIN actor author ON author.id = s.actor_id WHERE " + PUBLISHED, range, limit)
                .param("ownDomain", ownDomain)
                .query(RankedCount.MAPPER)
                .list();
    }

    public List<RankedCount> countAccountsByLanguage(LocalDate from, LocalDate to, int limit) {
        return jdbc.sql("""
                        SELECT d.language AS key, count(*) AS n FROM posting_default d
                        JOIN actor ON actor.id = d.actor_id
                        WHERE d.language IS NOT NULL AND %s AND %s
                        GROUP BY d.language ORDER BY n DESC, d.language LIMIT :limit
                        """.formatted(ActorSql.active("actor"), ActorSql.usedBetween("actor", ":from", ":to")))
                .param("from", from)
                .param("to", to)
                .param("limit", limit)
                .query(RankedCount.MAPPER)
                .list();
    }

    public DailyCounts countTagUses(String tag, DayRange range) {
        return tagged("count(*)", "s.id", tag, range);
    }

    public DailyCounts countTagAccounts(String tag, DayRange range) {
        return tagged("count(DISTINCT x.value)", "s.actor_id", tag, range);
    }

    public DailyCounts countTagServers(String tag, DayRange range, String ownDomain) {
        return published(DailyCounts.sql("count(DISTINCT x.value)",
                "SELECT " + PUBLISHED_DAY + " AS day, " + AUTHOR_SERVER + " AS value " + TAGGED), range)
                .param("tag", tag)
                .param("ownDomain", ownDomain)
                .query(DailyCounts.EXTRACTOR);
    }

    public List<RankedCount> countTagByServer(String tag, DayRange range, String ownDomain, int limit) {
        return ranked(AUTHOR_SERVER, TAGGED, range, limit)
                .param("tag", tag)
                .param("ownDomain", ownDomain)
                .query(RankedCount.MAPPER)
                .list();
    }

    public List<RankedCount> countTagByLanguage(String tag, DayRange range, int limit) {
        return ranked(LANGUAGE, TAGGED, range, limit)
                .param("tag", tag)
                .query(RankedCount.MAPPER)
                .list();
    }

    public DailyCounts countOnServer(ServerAccounts server, DayRange range) {
        return onServer(DailyCounts.sql("count(*)", "SELECT " + PUBLISHED_DAY
                + " AS day FROM actor a JOIN status s ON s.actor_id = a.id WHERE " + server.matches("a")), server, range);
    }

    /**
     * Adds up the attachments that have a copy here. One whose copy was removed keeps its size, so that's not enough to go by.
     */
    public DailyCounts sumAttachmentBytes(ServerAccounts server, DayRange range) {
        return onServer(DailyCounts.sql("coalesce(sum(x.size), 0)", "SELECT " + DayRange.dayOf("m.created_at")
                + " AS day, m.file_size AS size FROM actor a JOIN media_attachment m ON m.account_id = a.id"
                + " WHERE m.file_name IS NOT NULL AND " + server.matches("a")), server, range);
    }

    public List<RankedCount> countOnServerByLanguage(ServerAccounts server, DayRange range, int limit) {
        return ranked(LANGUAGE, "FROM actor a JOIN status s ON s.actor_id = a.id WHERE s.reblog_of_id IS NULL AND "
                + server.matches("a") + " AND " + PUBLISHED, range, limit)
                .param("domain", server.domain())
                .query(RankedCount.MAPPER)
                .list();
    }

    private DailyCounts tagged(String aggregate, String value, String tag, DayRange range) {
        return published(DailyCounts.sql(aggregate, "SELECT " + PUBLISHED_DAY + " AS day, " + value + " AS value " + TAGGED), range)
                .param("tag", tag)
                .query(DailyCounts.EXTRACTOR);
    }

    private DailyCounts onServer(String sql, ServerAccounts server, DayRange range) {
        return jdbc.sql(sql)
                .param("domain", server.domain())
                .param("start", range.start())
                .param("end", range.end())
                .query(DailyCounts.EXTRACTOR);
    }

    private JdbcClient.StatementSpec ranked(String key, String from, DayRange range, int limit) {
        return published("SELECT ranked.key, count(*) AS n FROM (SELECT " + key + " AS key " + from
                + ") ranked GROUP BY ranked.key ORDER BY n DESC, ranked.key LIMIT :limit", range)
                .param("limit", limit);
    }

    private JdbcClient.StatementSpec published(String sql, DayRange range) {
        return jdbc.sql(sql)
                .param("start", range.start())
                .param("end", range.end())
                .param("firstId", StatusIds.firstAt(sinceEpoch(range.start().minus(ID_MARGIN))));
    }

    /**
     * An ID can't hold an earlier time, and would sort after every other.
     */
    private static Instant sinceEpoch(OffsetDateTime time) {
        var instant = time.toInstant();
        return instant.isBefore(Instant.EPOCH) ? Instant.EPOCH : instant;
    }
}
