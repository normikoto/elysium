package dev.biribiri.elysium.graph.internal;

import dev.biribiri.elysium.actor.DailyCounts;
import dev.biribiri.elysium.actor.DayRange;
import dev.biribiri.elysium.actor.RankedCount;
import dev.biribiri.elysium.actor.ServerAccounts;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * Counts the accepted follows to and from other servers' accounts.
 */
@Repository
public class FollowCountRepository {

    private final JdbcClient jdbc;

    FollowCountRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * @param byServer whether to count follows by the server's accounts, rather than follows of them
     */
    public DailyCounts count(ServerAccounts server, DayRange range, boolean byServer) {
        return jdbc.sql(DailyCounts.sql("count(*)", """
                        SELECT %s AS day FROM follow f
                        JOIN actor a ON a.id = %s
                        WHERE f.state = 'accepted' AND %s
                        """.formatted(DayRange.dayOf("f.created_at"), byServer ? "f.follower_id" : "f.followed_id",
                        server.matches("a"))))
                .param("domain", server.domain())
                .param("start", range.start())
                .param("end", range.end())
                .query(DailyCounts.EXTRACTOR);
    }

    public List<RankedCount> mostFollowed(ServerAccounts server, int limit) {
        return jdbc.sql("""
                        SELECT a.username AS key, count(f.id) AS n FROM actor a
                        LEFT JOIN follow f ON f.followed_id = a.id AND f.state = 'accepted'
                        WHERE a.deleted_at IS NULL AND %s
                        GROUP BY a.id ORDER BY n DESC, a.username, a.id LIMIT :limit
                        """.formatted(server.matches("a")))
                .param("domain", server.domain())
                .param("limit", limit)
                .query(RankedCount.MAPPER)
                .list();
    }
}
