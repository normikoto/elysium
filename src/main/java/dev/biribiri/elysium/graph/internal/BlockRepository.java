package dev.biribiri.elysium.graph.internal;

import dev.biribiri.elysium.actor.ActorSql;
import dev.biribiri.elysium.actor.IdPage;
import dev.biribiri.elysium.graph.FollowEntry;
import dev.biribiri.elysium.graph.HiddenAccounts;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.net.URI;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Account blocks, and the questions of who refuses whom that they and server blocks answer together. Each block keeps
 * the {@code Block} activity behind it, so that an {@code Undo} can be matched to it. A local account's block can expire, and
 * only {@link #findByPair}, {@link #findByActivity}, and what removes blocks still see one that has.
 */
@Repository
public class BlockRepository {

    private static final RowMapper<Row> ROW_MAPPER = (rs, rowNum) -> new Row(
            rs.getObject("id", UUID.class),
            rs.getObject("account_id", UUID.class),
            rs.getObject("target_id", UUID.class),
            rs.getString("activity_uri"),
            rs.getObject("activity_at", OffsetDateTime.class).toInstant(),
            nullableTime(rs, "expires_at"));

    private static final String COLUMNS = "id, account_id, target_id, activity_uri, activity_at, expires_at";

    private final JdbcClient jdbc;

    BlockRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Row> findByPair(UUID accountId, UUID targetId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM account_block WHERE account_id = :account AND target_id = :target")
                .param("account", accountId)
                .param("target", targetId)
                .query(ROW_MAPPER)
                .optional();
    }

    public Optional<Row> findByActivity(UUID accountId, String activityUri) {
        return jdbc.sql("""
                        SELECT %s FROM account_block
                        WHERE account_id = :account AND md5(activity_uri) = md5(:activity) AND activity_uri = :activity
                        """.formatted(COLUMNS))
                .param("account", accountId)
                .param("activity", activityUri)
                .query(ROW_MAPPER)
                .optional();
    }

    /**
     * @param expiresAt when it ends, or null if it doesn't
     * @return whether it was inserted, which it isn't if the account already blocks the target
     */
    public boolean insert(UUID accountId, UUID targetId, String activityUri, Instant activityAt,
                          @Nullable Instant expiresAt) {
        return jdbc.sql("""
                        INSERT INTO account_block (id, account_id, target_id, activity_uri, activity_at, expires_at)
                        VALUES (:id, :account, :target, :activity, :activityAt, :expiresAt)
                        ON CONFLICT (account_id, target_id) DO NOTHING
                        """)
                .param("id", UUID.randomUUID())
                .param("account", accountId)
                .param("target", targetId)
                .param("activity", activityUri)
                .param("activityAt", time(activityAt))
                .param("expiresAt", expiresAt == null ? null : time(expiresAt), Types.TIMESTAMP_WITH_TIMEZONE)
                .update() > 0;
    }

    /**
     * Changes when a block ends, leaving when it was made.
     *
     * @param expiresAt null if it doesn't end
     */
    public void changeExpiry(UUID id, @Nullable Instant expiresAt) {
        jdbc.sql("UPDATE account_block SET expires_at = :expiresAt WHERE id = :id")
                .param("id", id)
                .param("expiresAt", expiresAt == null ? null : time(expiresAt), Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
    }

    /**
     * Puts an expired block back in effect, as one made now.
     *
     * @param expiresAt null if it doesn't end
     */
    public void renew(UUID id, @Nullable Instant expiresAt) {
        jdbc.sql("UPDATE account_block SET expires_at = :expiresAt, created_at = now() WHERE id = :id")
                .param("id", id)
                .param("expiresAt", expiresAt == null ? null : time(expiresAt), Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
    }

    /**
     * @return when the account's current blocks of these accounts end, leaving out those that don't
     */
    public Map<UUID, Instant> findExpiries(UUID accountId, Collection<UUID> targetIds) {
        var found = new HashMap<UUID, Instant>();
        if (targetIds.isEmpty()) {
            return found;
        }
        jdbc.sql("""
                        SELECT target_id, expires_at FROM account_block
                        WHERE account_id = :account AND target_id IN (:targets) AND expires_at > now()
                        """)
                .param("account", accountId)
                .param("targets", targetIds)
                .query(rs -> {
                    found.put(rs.getObject("target_id", UUID.class),
                            rs.getObject("expires_at", OffsetDateTime.class).toInstant());
                });
        return found;
    }

    /**
     * @return the blocks that have expired, longest ago first
     */
    public List<Row> findExpired(int limit) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM account_block WHERE expires_at <= now() ORDER BY expires_at LIMIT :limit")
                .param("limit", limit)
                .query(ROW_MAPPER)
                .list();
    }

    /**
     * Removes a block if it's still expired, since it can have been renewed after it was found.
     *
     * @return whether it was removed
     */
    public boolean deleteIfExpired(UUID id) {
        return jdbc.sql("DELETE FROM account_block WHERE id = :id AND expires_at <= now()").param("id", id).update() > 0;
    }

    public void replaceActivity(UUID id, String activityUri, Instant activityAt) {
        jdbc.sql("UPDATE account_block SET activity_uri = :activity, activity_at = :activityAt WHERE id = :id")
                .param("id", id)
                .param("activity", activityUri)
                .param("activityAt", time(activityAt))
                .update();
    }

    public Optional<Row> deletePair(UUID accountId, UUID targetId) {
        return jdbc.sql("DELETE FROM account_block WHERE account_id = :account AND target_id = :target RETURNING " + COLUMNS)
                .param("account", accountId)
                .param("target", targetId)
                .query(ROW_MAPPER)
                .optional();
    }

    public void deleteByActivity(UUID accountId, String activityUri) {
        jdbc.sql("""
                        DELETE FROM account_block
                        WHERE account_id = :account AND md5(activity_uri) = md5(:activity) AND activity_uri = :activity
                        """)
                .param("account", accountId)
                .param("activity", activityUri)
                .update();
    }

    public void deleteByPair(UUID accountId, UUID targetId, Instant arrivedBy) {
        jdbc.sql("""
                        DELETE FROM account_block
                        WHERE account_id = :account AND target_id = :target AND activity_at <= :arrivedBy
                        """)
                .param("account", accountId)
                .param("target", targetId)
                .param("arrivedBy", time(arrivedBy))
                .update();
    }

    public boolean existsThrough(UUID accountId, UUID targetId, String activityUri) {
        return jdbc.sql("""
                        SELECT EXISTS (SELECT 1 FROM account_block b
                                       WHERE b.account_id = :account AND b.target_id = :target
                                         AND b.activity_uri = :activity AND %s)
                        """.formatted(GraphSql.current("b")))
                .param("account", accountId)
                .param("target", targetId)
                .param("activity", activityUri)
                .query(Boolean.class)
                .single();
    }

    /**
     * @return whether the account blocks the other, or the other's server
     */
    public boolean refuses(UUID accountId, UUID otherId) {
        return jdbc.sql("""
                        SELECT EXISTS (SELECT 1 FROM account_block b
                                       WHERE b.account_id = :account AND b.target_id = :other AND %s)
                            OR EXISTS (SELECT 1 FROM actor o WHERE o.id = :other AND %s)
                        """.formatted(GraphSql.current("b"), GraphSql.domainBlocked(":account", "o")))
                .param("account", accountId)
                .param("other", otherId)
                .query(Boolean.class)
                .single();
    }

    /**
     * @return those of the accounts that block the viewer or the viewer's server
     */
    public Set<UUID> refusing(UUID viewerId, Collection<UUID> accountIds) {
        if (accountIds.isEmpty()) {
            return Set.of();
        }
        return new HashSet<>(jdbc.sql("""
                        SELECT o.id FROM actor o, actor v
                        WHERE o.id IN (:accounts) AND v.id = :viewer
                          AND (EXISTS (SELECT 1 FROM account_block b
                                       WHERE b.account_id = o.id AND b.target_id = v.id AND %s)
                               OR %s)
                        """.formatted(GraphSql.current("b"), GraphSql.domainBlocked("o.id", "v")))
                .param("viewer", viewerId)
                .param("accounts", accountIds)
                .query((rs, _) -> rs.getObject(1, UUID.class))
                .list());
    }

    /**
     * @return those of the accounts that block the sender or the sender's server
     */
    public Set<UUID> refusingSender(Collection<UUID> accountIds, URI senderUri) {
        if (accountIds.isEmpty()) {
            return Set.of();
        }
        return new HashSet<>(jdbc.sql("""
                        SELECT o.id FROM actor o, actor v
                        WHERE o.id IN (:accounts) AND v.uri = :sender
                          AND (EXISTS (SELECT 1 FROM account_block b
                                       WHERE b.account_id = o.id AND b.target_id = v.id AND %s)
                               OR %s)
                        """.formatted(GraphSql.current("b"), GraphSql.domainBlocked("o.id", "v")))
                .param("sender", senderUri.toString())
                .param("accounts", accountIds)
                .query((rs, _) -> rs.getObject(1, UUID.class))
                .list());
    }

    /**
     * The sender has to be stored, or nobody counts.
     *
     * @return whether the actor is local and doesn't refuse the sender, or is remote and has an active local follower that
     * doesn't
     */
    public boolean isAcceptedThrough(URI actorUri, URI senderUri) {
        return jdbc.sql("""
                        SELECT EXISTS (
                            SELECT 1 FROM actor p, actor v
                            WHERE p.uri = :actor AND v.uri = :sender
                              AND CASE WHEN p.is_local THEN %s
                                       ELSE EXISTS (
                                           SELECT 1 FROM follow f JOIN actor o ON o.id = f.follower_id
                                           WHERE f.followed_id = p.id AND f.state = 'accepted' AND o.is_local
                                             AND %s AND %s)
                                  END
                        )
                        """.formatted(accepts("p.id"), ActorSql.active("o"), accepts("o.id")))
                .param("actor", actorUri.toString())
                .param("sender", senderUri.toString())
                .query(Boolean.class)
                .single();
    }

    /**
     * Whether an account doesn't block the joined actor {@code v} or its server.
     */
    private static String accepts(String account) {
        return "NOT EXISTS (SELECT 1 FROM account_block b WHERE b.account_id = " + account + " AND b.target_id = v.id"
                + " AND " + GraphSql.current("b") + ")"
                + " AND NOT " + GraphSql.domainBlocked(account, "v");
    }

    /**
     * @return the blocks between the viewer and any of these accounts, in either direction
     */
    public List<Row> findPairsWith(UUID viewerId, Collection<UUID> otherIds) {
        if (otherIds.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("""
                        SELECT %s FROM account_block b
                        WHERE ((account_id = :viewer AND target_id IN (:others))
                            OR (target_id = :viewer AND account_id IN (:others)))
                          AND %s
                        """.formatted(COLUMNS, GraphSql.current("b")))
                .param("viewer", viewerId)
                .param("others", otherIds)
                .query(ROW_MAPPER)
                .list();
    }

    /**
     * @return those of the accounts whose servers the viewer has blocked
     */
    public Set<UUID> domainBlockedAmong(UUID viewerId, Collection<UUID> otherIds) {
        if (otherIds.isEmpty()) {
            return Set.of();
        }
        return new HashSet<>(jdbc.sql("SELECT o.id FROM actor o WHERE o.id IN (:others) AND " + GraphSql.domainBlocked(":viewer", "o"))
                .param("viewer", viewerId)
                .param("others", otherIds)
                .query((rs, _) -> rs.getObject(1, UUID.class))
                .list());
    }

    /**
     * @return those of the accounts that the viewer shouldn't see in timelines or threads, as
     * {@link HiddenAccounts#visibleInTimelines} decides
     */
    public Set<UUID> hiddenAmong(UUID viewerId, Collection<UUID> accountIds) {
        if (accountIds.isEmpty()) {
            return Set.of();
        }
        return new HashSet<>(jdbc.sql("SELECT a.id FROM actor a WHERE a.id IN (:accounts) AND NOT "
                        + HiddenAccounts.visibleInTimelines("a"))
                .param("viewer", viewerId)
                .param("accounts", accountIds)
                .query((rs, _) -> rs.getObject(1, UUID.class))
                .list());
    }

    /**
     * @param reason the SQL for why an actor joined as {@code a} is hidden
     * @return each account that's hidden, and why
     */
    public Map<UUID, String> hidingReasons(UUID viewerId, Collection<UUID> accountIds, String reason) {
        if (accountIds.isEmpty()) {
            return Map.of();
        }
        var reasons = new HashMap<UUID, String>();
        jdbc.sql("SELECT a.id, " + reason + " AS reason FROM actor a WHERE a.id IN (:accounts)")
                .param("viewer", viewerId)
                .param("accounts", accountIds)
                .query((rs, row) -> {
                    if (rs.getString("reason") != null) {
                        reasons.put(rs.getObject("id", UUID.class), rs.getString("reason"));
                    }
                    return true;
                })
                .list();
        return reasons;
    }

    /**
     * Lists the accounts an account blocks, newest first, leaving out expired blocks and suspended and deleted accounts.
     * The oldest entry on a page can also be identified by its account.
     */
    public List<FollowEntry> findPage(UUID accountId, IdPage page) {
        return Pages.find(jdbc, "account_block", " AND " + GraphSql.current("r"), accountId, page);
    }

    public void deleteForActor(UUID actorId) {
        jdbc.sql("DELETE FROM account_block WHERE account_id = :id OR target_id = :id").param("id", actorId).update();
    }

    /**
     * Removes the blocks that these actors made, which are of local accounts, since only local accounts block remote ones.
     */
    public void deleteMadeBy(Collection<UUID> actorIds) {
        jdbc.sql("DELETE FROM account_block WHERE account_id IN (:ids)").param("ids", actorIds).update();
    }

    public boolean isUndone(String activityUri, String actorUri) {
        return jdbc.sql("""
                        SELECT EXISTS (
                            SELECT 1 FROM undone_block
                            WHERE md5(activity_uri) = md5(:activity) AND md5(actor_uri) = md5(:actor)
                              AND activity_uri = :activity AND actor_uri = :actor
                        )
                        """)
                .param("activity", activityUri)
                .param("actor", actorUri)
                .query(Boolean.class)
                .single();
    }

    public void markUndone(String activityUri, String actorUri, Instant undoneAt) {
        jdbc.sql("""
                        INSERT INTO undone_block (activity_uri, actor_uri, undone_at)
                        VALUES (:activity, :actor, :undoneAt)
                        ON CONFLICT (md5(activity_uri), md5(actor_uri))
                        DO UPDATE SET undone_at = GREATEST(undone_block.undone_at, EXCLUDED.undone_at)
                        """)
                .param("activity", activityUri)
                .param("actor", actorUri)
                .param("undoneAt", time(undoneAt))
                .update();
    }

    /**
     * @return whether an {@code Undo} covers a block of the target by the actor that arrived at this time
     */
    public boolean isPairUndone(String actorUri, UUID targetId, Instant activityAt) {
        return jdbc.sql("""
                        SELECT EXISTS (
                            SELECT 1 FROM undone_block_pair
                            WHERE md5(actor_uri) = md5(:actor) AND target_id = :target
                              AND actor_uri = :actor AND undone_at >= :activityAt
                        )
                        """)
                .param("actor", actorUri)
                .param("target", targetId)
                .param("activityAt", time(activityAt))
                .query(Boolean.class)
                .single();
    }

    public void markPairUndone(String actorUri, UUID targetId, Instant undoneAt) {
        jdbc.sql("""
                        INSERT INTO undone_block_pair (actor_uri, target_id, undone_at)
                        VALUES (:actor, :target, :undoneAt)
                        ON CONFLICT (md5(actor_uri), target_id)
                        DO UPDATE SET undone_at = GREATEST(undone_block_pair.undone_at, EXCLUDED.undone_at)
                        """)
                .param("actor", actorUri)
                .param("target", targetId)
                .param("undoneAt", time(undoneAt))
                .update();
    }

    private static @Nullable Instant nullableTime(ResultSet rs, String column) throws SQLException {
        var time = rs.getObject(column, OffsetDateTime.class);
        return time == null ? null : time.toInstant();
    }

    private static OffsetDateTime time(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }

    /**
     * @param accountId  who blocks
     * @param activityAt when the activity behind it first arrived
     * @param expiresAt  when it ends, or null if it doesn't
     */
    public record Row(UUID id, UUID accountId, UUID targetId, String activityUri, Instant activityAt,
                      @Nullable Instant expiresAt) {
    }

    /**
     * @return whether a local account has a block of the account that hasn't expired
     */
    public boolean hasLocalBlockers(UUID targetId) {
        return jdbc.sql("""
                        SELECT EXISTS (SELECT 1 FROM account_block b JOIN actor a ON a.id = b.account_id AND a.is_local
                                       WHERE b.target_id = :target AND %s)
                        """.formatted(GraphSql.current("b")))
                .param("target", targetId)
                .query(Boolean.class)
                .single();
    }

    /**
     * @return local accounts' blocks of the account that haven't expired
     */
    public List<Row> findLocalBlocks(UUID targetId) {
        return jdbc.sql("""
                        SELECT %s FROM account_block b
                        WHERE b.target_id = :target AND %s
                          AND EXISTS (SELECT 1 FROM actor a WHERE a.id = b.account_id AND a.is_local)
                        """.formatted(COLUMNS, GraphSql.current("b")))
                .param("target", targetId)
                .query(ROW_MAPPER)
                .list();
    }
}
