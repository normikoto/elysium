package dev.biribiri.elysium.graph.internal;

import dev.biribiri.elysium.actor.ActorSql;
import dev.biribiri.elysium.actor.IdPage;
import dev.biribiri.elysium.graph.FollowCounts;
import dev.biribiri.elysium.graph.FollowEntry;
import dev.biribiri.elysium.graph.FollowOptions;
import dev.biribiri.elysium.graph.SentFollow;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.net.URI;
import java.sql.Array;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Follows, and requests to follow that are waiting for an answer, which are rows in {@code follow} in the
 * {@code pending} state. A follow that federates keeps the {@code Follow} activity behind it, so that an {@code Accept},
 * {@code Reject}, or {@code Undo} can be matched to it.
 */
@Repository
public class FollowRepository {

    private static final RowMapper<Row> ROW_MAPPER = (rs, rowNum) -> new Row(
            rs.getObject("followed_id", UUID.class),
            rs.getString("activity_uri"),
            rs.getObject("activity_at", OffsetDateTime.class).toInstant(),
            "accepted".equals(rs.getString("state")),
            rs.getObject("id", UUID.class));

    /**
     * Leaves out follows whose other actor, joined as {@code a}, is suspended or deleted.
     */
    private static final String ACTIVE_OTHER = ActorSql.active("a");

    private final JdbcClient jdbc;

    FollowRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Makes others using the same key wait until this transaction ends.
     */
    public void lock(String key) {
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(:key, 0))")
                .param("key", key)
                .query(rs -> {
                });
    }

    public Optional<Row> findByPair(UUID followerId, UUID followedId) {
        return jdbc.sql("""
                        SELECT id, followed_id, activity_uri, activity_at, state FROM follow
                        WHERE follower_id = :followerId AND followed_id = :followedId
                        """)
                .param("followerId", followerId)
                .param("followedId", followedId)
                .query(ROW_MAPPER)
                .optional();
    }

    /**
     * A server can reuse a {@code Follow}'s ID for another account once the first activity has been cleaned up here, so an
     * ID can be behind follows of more than one account.
     *
     * @return the follows this activity is behind
     */
    public List<Row> findByActivity(UUID followerId, String activityUri) {
        return jdbc.sql("""
                        SELECT id, followed_id, activity_uri, activity_at, state FROM follow
                        WHERE follower_id = :followerId AND activity_uri = :activityUri
                        """)
                .param("followerId", followerId)
                .param("activityUri", activityUri)
                .query(ROW_MAPPER)
                .list();
    }

    /**
     * Stores a request that waits for the account followed to approve it. A request that's already waiting takes this
     * activity, while an accepted follow is left as it is.
     */
    public void savePending(UUID followerId, UUID followedId, String activityUri, Instant activityAt) {
        jdbc.sql("""
                        INSERT INTO follow (id, follower_id, followed_id, state, activity_uri, activity_at)
                        VALUES (:id, :followerId, :followedId, 'pending', :activityUri, :activityAt)
                        ON CONFLICT (follower_id, followed_id)
                        DO UPDATE SET activity_uri = EXCLUDED.activity_uri, activity_at = EXCLUDED.activity_at
                        WHERE follow.state = 'pending'
                        """)
                .param("id", UUID.randomUUID())
                .param("followerId", followerId)
                .param("followedId", followedId)
                .param("activityUri", activityUri)
                .param("activityAt", time(activityAt))
                .update();
    }

    /**
     * Accepts a request to follow an account here. It counts as following from now, so that it doesn't get followers-only
     * statuses posted while it waited.
     *
     * @return the follow, if a request was waiting
     */
    public Optional<Row> authorize(UUID followerId, UUID followedId) {
        return jdbc.sql("""
                        UPDATE follow SET state = 'accepted', created_at = now()
                        WHERE follower_id = :followerId AND followed_id = :followedId AND state = 'pending'
                        RETURNING id, followed_id, activity_uri, activity_at, state
                        """)
                .param("followerId", followerId)
                .param("followedId", followedId)
                .query(ROW_MAPPER)
                .optional();
    }

    /**
     * @return the removed request, if one was waiting
     */
    public Optional<Row> deletePending(UUID followerId, UUID followedId) {
        return jdbc.sql("""
                        DELETE FROM follow
                        WHERE follower_id = :followerId AND followed_id = :followedId AND state = 'pending'
                        RETURNING id, followed_id, activity_uri, activity_at, state
                        """)
                .param("followerId", followerId)
                .param("followedId", followedId)
                .query(ROW_MAPPER)
                .optional();
    }

    /**
     * @param after only return IDs that sort after this one, in PostgreSQL's order
     * @return who has asked to follow an account, in order of their IDs, whatever state their accounts are in
     */
    public List<UUID> findRequesterIds(UUID followedId, UUID after, int limit) {
        return jdbc.sql("""
                        SELECT follower_id FROM follow
                        WHERE followed_id = :followedId AND state = 'pending' AND follower_id > :after
                        ORDER BY follower_id
                        LIMIT :limit
                        """)
                .param("followedId", followedId)
                .param("after", after)
                .param("limit", limit)
                .query((rs, _) -> rs.getObject(1, UUID.class))
                .list();
    }

    /**
     * @return whether an admin has limited the actor or its server, so that its follows wait for approval
     */
    public boolean isLimited(UUID actorId) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM actor a WHERE a.id = :id AND " + ActorSql.limited("a") + ")")
                .param("id", actorId)
                .query(Boolean.class)
                .single();
    }

    /**
     * @return whether the follower follows the actor, and has been accepted, through this activity
     */
    public boolean isAcceptedThrough(UUID followerId, UUID followedId, String activityUri) {
        return jdbc.sql("""
                        SELECT EXISTS (
                            SELECT 1 FROM follow
                            WHERE follower_id = :followerId AND followed_id = :followedId AND activity_uri = :activityUri
                              AND state = 'accepted'
                        )
                        """)
                .param("followerId", followerId)
                .param("followedId", followedId)
                .param("activityUri", activityUri)
                .query(Boolean.class)
                .single();
    }

    public void saveAccepted(UUID followerId, UUID followedId, String activityUri, Instant activityAt) {
        jdbc.sql("""
                        INSERT INTO follow (id, follower_id, followed_id, state, activity_uri, activity_at)
                        VALUES (:id, :followerId, :followedId, 'accepted', :activityUri, :activityAt)
                        ON CONFLICT (follower_id, followed_id)
                        DO UPDATE SET state = 'accepted', activity_uri = EXCLUDED.activity_uri, activity_at = EXCLUDED.activity_at,
                            created_at = CASE WHEN follow.state = 'pending' THEN now() ELSE follow.created_at END
                        """)
                .param("id", UUID.randomUUID())
                .param("followerId", followerId)
                .param("followedId", followedId)
                .param("activityUri", activityUri)
                .param("activityAt", time(activityAt))
                .update();
    }

    /**
     * Inserts a follow by a local account, unless the two already have one.
     *
     * @param activityUri the {@code Follow} sent for it, or null for a follow of a local account
     * @param accepted    false if it waits for an answer
     * @return whether it was inserted
     */
    public boolean insertOutgoing(
            UUID id, UUID followerId, UUID followedId, @Nullable String activityUri, boolean accepted,
            FollowOptions options) {
        return jdbc.sql("""
                        INSERT INTO follow (id, follower_id, followed_id, state, activity_uri, show_reblogs, notify, languages)
                        VALUES (:id, :followerId, :followedId, :state, :activityUri, :reblogs, :notify,
                                NULLIF(CAST(:languages AS text[]), '{}'))
                        ON CONFLICT (follower_id, followed_id) DO NOTHING
                        """)
                .param("id", id)
                .param("followerId", followerId)
                .param("followedId", followedId)
                .param("state", accepted ? "accepted" : "pending")
                .param("activityUri", activityUri, Types.VARCHAR)
                .param("reblogs", options.reblogs().orElse(true))
                .param("notify", options.notifies().orElse(false))
                .param("languages", options.languages().orElse(List.of()).toArray(String[]::new))
                .update() > 0;
    }

    /**
     * Changes the options of a follow, or of a request that's waiting, leaving those that aren't given as they are.
     */
    public void updateOptions(UUID followerId, UUID followedId, FollowOptions options) {
        jdbc.sql("""
                        UPDATE follow SET
                            show_reblogs = COALESCE(:reblogs, show_reblogs),
                            notify = COALESCE(:notify, notify),
                            languages = CASE WHEN :setLanguages THEN NULLIF(CAST(:languages AS text[]), '{}')
                                ELSE languages END
                        WHERE follower_id = :followerId AND followed_id = :followedId
                        """)
                .param("followerId", followerId)
                .param("followedId", followedId)
                .param("reblogs", options.reblogs().orElse(null), Types.BOOLEAN)
                .param("notify", options.notifies().orElse(null), Types.BOOLEAN)
                .param("setLanguages", options.languages().isPresent())
                .param("languages", options.languages().orElse(List.of()).toArray(String[]::new))
                .update();
    }

    /**
     * @return the options a follow or a waiting request has, all given, if there is one
     */
    public Optional<FollowOptions> findOptions(UUID followerId, UUID followedId) {
        return jdbc.sql("""
                        SELECT show_reblogs, notify, languages FROM follow
                        WHERE follower_id = :followerId AND followed_id = :followedId
                        """)
                .param("followerId", followerId)
                .param("followedId", followedId)
                .query((rs, row) -> FollowOptions.of(
                        rs.getBoolean("show_reblogs"), rs.getBoolean("notify"), languages(rs.getArray("languages"))))
                .optional();
    }

    /**
     * @return the active local accounts that follow this one, have been accepted, and want to be told of its statuses
     */
    public List<UUID> findNotifiedFollowerIds(UUID followedId) {
        return jdbc.sql("""
                        SELECT f.follower_id
                        FROM follow f
                        JOIN actor a ON a.id = f.follower_id
                        WHERE f.followed_id = :followedId AND f.state = 'accepted' AND f.notify AND a.is_local
                          AND %s
                        """.formatted(ActorSql.active("a")))
                .param("followedId", followedId)
                .query((rs, _) -> rs.getObject(1, UUID.class))
                .list();
    }

    private static List<String> languages(@Nullable Array array) throws SQLException {
        return array == null ? List.of() : List.of((String[]) array.getArray());
    }

    /**
     * @return the removed follow, if there was one
     */
    public Optional<Row> deletePair(UUID followerId, UUID followedId) {
        return jdbc.sql("""
                        DELETE FROM follow WHERE follower_id = :followerId AND followed_id = :followedId
                        RETURNING id, followed_id, activity_uri, activity_at, state
                        """)
                .param("followerId", followerId)
                .param("followedId", followedId)
                .query(ROW_MAPPER)
                .optional();
    }

    /**
     * Accepts a follow that's waiting for an answer from the actor followed.
     *
     * @return the follower, if one was waiting
     */
    public Optional<UUID> acceptOutgoing(UUID followedId, String activityUri) {
        return jdbc.sql("""
                        UPDATE follow SET state = 'accepted'
                        WHERE followed_id = :followedId AND activity_uri = :activityUri AND state = 'pending'
                        RETURNING follower_id
                        """)
                .param("followedId", followedId)
                .param("activityUri", activityUri)
                .query(UUID.class)
                .optional();
    }

    /**
     * Like {@link #acceptOutgoing(UUID, String)}, for whatever follow the two actors have.
     */
    public boolean acceptOutgoing(UUID followerId, UUID followedId) {
        return jdbc.sql("""
                        UPDATE follow SET state = 'accepted'
                        WHERE follower_id = :followerId AND followed_id = :followedId AND state = 'pending'
                        """)
                .param("followerId", followerId)
                .param("followedId", followedId)
                .update() > 0;
    }

    /**
     * @return whether a follow was removed
     */
    public boolean deleteOutgoing(UUID followedId, String activityUri) {
        return jdbc.sql("DELETE FROM follow WHERE followed_id = :followedId AND activity_uri = :activityUri")
                .param("followedId", followedId)
                .param("activityUri", activityUri)
                .update() > 0;
    }

    /**
     * @return whether a follow with this activity behind it exists, accepted or not
     */
    public boolean existsOutgoing(UUID followerId, UUID followedId, String activityUri) {
        return jdbc.sql("""
                        SELECT EXISTS (
                            SELECT 1 FROM follow
                            WHERE follower_id = :followerId AND followed_id = :followedId AND activity_uri = :activityUri
                        )
                        """)
                .param("followerId", followerId)
                .param("followedId", followedId)
                .param("activityUri", activityUri)
                .query(Boolean.class)
                .single();
    }

    /**
     * @return every follow, accepted or not, from the viewer to any of these accounts, or from any of them to the viewer
     */
    public List<Pair> findPairsWith(UUID viewerId, Collection<UUID> otherIds) {
        if (otherIds.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("""
                        SELECT follower_id, followed_id, state, show_reblogs, notify, languages FROM follow
                        WHERE (follower_id = :viewerId AND followed_id IN (:otherIds))
                           OR (followed_id = :viewerId AND follower_id IN (:otherIds))
                        """)
                .param("viewerId", viewerId)
                .param("otherIds", otherIds)
                .query((rs, row) -> new Pair(
                        rs.getObject("follower_id", UUID.class),
                        rs.getObject("followed_id", UUID.class),
                        "accepted".equals(rs.getString("state")),
                        rs.getBoolean("show_reblogs"),
                        rs.getBoolean("notify"),
                        languages(rs.getArray("languages"))))
                .list();
    }

    /**
     * @return the follows of remote accounts by a local account, accepted or not
     */
    public List<SentFollow> findSent(UUID followerId) {
        return jdbc.sql("""
                        SELECT f.followed_id, f.activity_uri FROM follow f JOIN actor a ON a.id = f.followed_id
                        WHERE f.follower_id = :followerId AND NOT a.is_local AND f.activity_uri IS NOT NULL
                        """)
                .param("followerId", followerId)
                .query((rs, _) -> new SentFollow(rs.getObject("followed_id", UUID.class), rs.getString("activity_uri")))
                .list();
    }

    public List<UUID> findFollowedIds(UUID followerId) {
        return jdbc.sql("SELECT followed_id FROM follow WHERE follower_id = :followerId AND state = 'accepted'")
                .param("followerId", followerId)
                .query((rs, _) -> rs.getObject(1, UUID.class))
                .list();
    }

    /**
     * In the order {@link dev.biribiri.elysium.actor.ActorService#findActiveByUsernamePrefix} uses, so that searching only
     * followed accounts pages the same way as searching all of them.
     */
    public List<UUID> findFollowedIdsByUsernamePrefix(UUID followerId, String prefix, int limit, int offset) {
        return jdbc.sql("""
                        SELECT a.id FROM follow f
                        JOIN actor a ON a.id = f.followed_id
                        WHERE f.follower_id = :followerId AND f.state = 'accepted' AND %s
                          AND %s
                        ORDER BY a.id DESC
                        LIMIT :limit OFFSET :offset
                        """.formatted(ACTIVE_OTHER, ActorSql.usernameStartsWith("a", "prefix")))
                .param("followerId", followerId)
                .param("prefix", ActorSql.usernamePrefixPattern(prefix))
                .param("limit", limit)
                .param("offset", offset)
                .query((rs, _) -> rs.getObject(1, UUID.class))
                .list();
    }

    public boolean isFollowing(UUID followerId, UUID followedId) {
        return jdbc.sql("""
                        SELECT EXISTS (
                            SELECT 1 FROM follow
                            WHERE follower_id = :followerId AND followed_id = :followedId AND state = 'accepted'
                        )
                        """)
                .param("followerId", followerId)
                .param("followedId", followedId)
                .query(Boolean.class)
                .single();
    }

    /**
     * Like {@link #isFollowing}, for a follow that started at or before this time, as {@link #findFollowerInboxesAsOf}
     * counts it.
     */
    public boolean wasFollowingAsOf(UUID followerId, UUID followedId, Instant time) {
        return jdbc.sql("""
                        SELECT EXISTS (
                            SELECT 1 FROM follow
                            WHERE follower_id = :followerId AND followed_id = :followedId AND state = 'accepted'
                              AND created_at <= :time
                        )
                        """)
                .param("followerId", followerId)
                .param("followedId", followedId)
                .param("time", time(time))
                .query(Boolean.class)
                .single();
    }

    /**
     * Like {@link #wasFollowingAsOf}, for any follower whose own domain is this one.
     */
    public boolean anyFollowerOnDomainAsOf(String domain, UUID followedId, Instant time) {
        return jdbc.sql("""
                        SELECT EXISTS (
                            SELECT 1 FROM follow f JOIN actor a ON a.id = f.follower_id
                            WHERE a.domain = :domain AND f.followed_id = :followedId AND f.state = 'accepted'
                              AND f.created_at <= :time
                        )
                        """)
                .param("domain", domain)
                .param("followedId", followedId)
                .param("time", time(time))
                .query(Boolean.class)
                .single();
    }

    /**
     * Lists an account's accepted followers, or the accounts it follows, leaving out suspended and deleted ones.
     *
     * @param followers true for its followers, and false for the accounts it follows
     */
    public List<FollowEntry> findPage(UUID actorId, boolean followers, IdPage page) {
        return findPage(actorId, followers, "accepted", page);
    }

    /**
     * Lists the requests waiting for an account to approve them, leaving out suspended and deleted followers.
     */
    public List<FollowEntry> findRequestPage(UUID followedId, IdPage page) {
        return findPage(followedId, true, "pending", page);
    }

    private List<FollowEntry> findPage(UUID actorId, boolean followers, String state, IdPage page) {
        var self = followers ? "r.followed_id" : "r.follower_id";
        var other = followers ? "r.follower_id" : "r.followed_id";
        var sql = new StringBuilder("SELECT r.id, a.id AS other_id, a.uri AS other_uri FROM follow r JOIN actor a ON a.id = ")
                .append(other).append(" WHERE ").append(self).append(" = :actorId AND r.state = :state AND ")
                .append(ACTIVE_OTHER);
        var parameters = new HashMap<String, Object>();
        parameters.put("actorId", actorId);
        parameters.put("state", state);
        // A cursor whose follow has since been removed matches nothing, so its page is empty.
        if (page.maxId() != null) {
            var maxId = state.equals("accepted")
                    ? Pages.maxId("follow", self + " = :actorId AND " + other + " = :maxId AND r.state = :state")
                    : ":maxId";
            sql.append(" AND (r.created_at, r.id) < (SELECT created_at, id FROM follow WHERE id = ")
                    .append(maxId).append(")");
            parameters.put("maxId", page.maxId());
        }
        var ascending = page.minId() != null;
        if (ascending) {
            sql.append(" AND (r.created_at, r.id) > (SELECT created_at, id FROM follow WHERE id = :minId)");
            parameters.put("minId", page.minId());
        } else if (page.sinceId() != null) {
            sql.append(" AND (r.created_at, r.id) > (SELECT created_at, id FROM follow WHERE id = :sinceId)");
            parameters.put("sinceId", page.sinceId());
        }
        sql.append(ascending ? " ORDER BY r.created_at ASC, r.id ASC" : " ORDER BY r.created_at DESC, r.id DESC")
                .append(" LIMIT :limit");
        parameters.put("limit", page.limit());
        var found = jdbc.sql(sql.toString())
                .params(parameters)
                .query((rs, row) -> new FollowEntry(
                        rs.getObject("id", UUID.class),
                        rs.getObject("other_id", UUID.class),
                        URI.create(rs.getString("other_uri"))))
                .list();
        return ascending ? found.reversed() : found;
    }

    /**
     * Finds the accounts that a viewer follows which also follow each of these accounts, both follows accepted, leaving
     * out suspended and deleted ones.
     *
     * @return the followers of each account that has any, the most recent follow of it first
     */
    public Map<UUID, List<UUID>> findFollowersFollowedBy(UUID viewerId, Collection<UUID> actorIds) {
        if (actorIds.isEmpty()) {
            return Map.of();
        }
        var found = new HashMap<UUID, List<UUID>>();
        jdbc.sql("""
                        SELECT f.followed_id, f.follower_id FROM follow f
                        JOIN follow v ON v.followed_id = f.follower_id AND v.follower_id = :viewerId AND v.state = 'accepted'
                        JOIN actor a ON a.id = f.follower_id
                        WHERE f.followed_id IN (:ids) AND f.state = 'accepted' AND %s
                        ORDER BY f.created_at DESC, f.id DESC
                        """.formatted(ACTIVE_OTHER))
                .param("viewerId", viewerId)
                .param("ids", actorIds)
                .query(rs -> {
                    found.computeIfAbsent(rs.getObject("followed_id", UUID.class), id -> new ArrayList<>())
                            .add(rs.getObject("follower_id", UUID.class));
                });
        return found;
    }

    /**
     * Counts the accepted follows to and from each of these accounts, leaving out suspended and deleted actors.
     *
     * @return an entry for each account
     */
    public Map<UUID, FollowCounts> countFor(Collection<UUID> actorIds) {
        var followers = count(actorIds, true);
        var following = count(actorIds, false);
        var counts = new HashMap<UUID, FollowCounts>();
        for (var id : actorIds) {
            counts.put(id, new FollowCounts(followers.getOrDefault(id, 0L), following.getOrDefault(id, 0L)));
        }
        return counts;
    }

    /**
     * Counts the accepted followers of each of these accounts, or the accounts each follows, leaving out suspended and
     * deleted actors.
     *
     * @param followers true for followers, and false for the accounts followed
     * @return an entry for each account with any
     */
    public Map<UUID, Long> count(Collection<UUID> actorIds, boolean followers) {
        return count(actorIds, followers, "accepted");
    }

    /**
     * Counts the requests waiting for an account to approve them, leaving out suspended and deleted followers.
     */
    public long countRequests(UUID followedId) {
        return count(List.of(followedId), true, "pending").getOrDefault(followedId, 0L);
    }

    private Map<UUID, Long> count(Collection<UUID> actorIds, boolean followers, String state) {
        if (actorIds.isEmpty()) {
            return Map.of();
        }
        var self = followers ? "f.followed_id" : "f.follower_id";
        var other = followers ? "f.follower_id" : "f.followed_id";
        var counts = new HashMap<UUID, Long>();
        jdbc.sql("SELECT " + self + " AS id, count(*) AS n FROM follow f JOIN actor a ON a.id = " + other
                        + " WHERE " + self + " IN (:ids) AND f.state = :state AND " + ACTIVE_OTHER
                        + " GROUP BY " + self)
                .param("ids", actorIds)
                .param("state", state)
                .query(rs -> {
                    counts.put(rs.getObject("id", UUID.class), rs.getLong("n"));
                });
        return counts;
    }

    /**
     * @return one inbox for each server or actor to deliver to, using a server's shared inbox for the followers that have one
     */
    public List<URI> findFollowerInboxes(UUID followedId) {
        return jdbc.sql("""
                        SELECT DISTINCT COALESCE(a.shared_inbox_uri, a.inbox_uri)
                        FROM follow f JOIN actor a ON a.id = f.follower_id
                        WHERE f.followed_id = :followedId AND f.state = 'accepted' AND NOT a.is_local
                        """)
                .param("followedId", followedId)
                .query((rs, _) -> URI.create(rs.getString(1)))
                .list();
    }

    /**
     * @param domain a remote actor's domain, as stored
     * @return whether a local account follows any actor on that domain, leaving out suspended and deleted ones
     */
    public boolean hasLocalFollowersOn(String domain) {
        return jdbc.sql("""
                        SELECT EXISTS (
                            SELECT 1 FROM actor followed
                            JOIN follow f ON f.followed_id = followed.id
                            JOIN actor a ON a.id = f.follower_id
                            WHERE followed.domain = :domain AND NOT followed.is_local AND f.state = 'accepted'
                              AND a.is_local AND %s
                        )
                        """.formatted(ActorSql.active("a")))
                .param("domain", domain)
                .query(Boolean.class)
                .single();
    }

    /**
     * @return whether a local account follows an actor, leaving out suspended and deleted ones
     */
    public boolean hasLocalFollowers(URI followedUri) {
        return jdbc.sql("""
                        SELECT EXISTS (
                            SELECT 1 FROM follow f
                            JOIN actor a ON a.id = f.follower_id
                            JOIN actor followed ON followed.id = f.followed_id
                            WHERE followed.uri = :followedUri AND f.state = 'accepted' AND a.is_local
                              AND %s
                        )
                        """.formatted(ActorSql.active("a")))
                .param("followedUri", followedUri.toString())
                .query(Boolean.class)
                .single();
    }

    /**
     * @return the active local follower whose follow is the oldest
     */
    public Optional<UUID> findEarliestLocalFollowerId(URI followedUri) {
        return jdbc.sql("""
                        SELECT f.follower_id
                        FROM follow f
                        JOIN actor a ON a.id = f.follower_id
                        JOIN actor followed ON followed.id = f.followed_id
                        WHERE followed.uri = :followedUri AND f.state = 'accepted' AND a.is_local
                          AND %s
                        ORDER BY f.created_at, f.follower_id
                        LIMIT 1
                        """.formatted(ActorSql.active("a")))
                .param("followedUri", followedUri.toString())
                .query(UUID.class)
                .optional();
    }

    /**
     * @return the local accounts that follow an actor, leaving out suspended and deleted ones
     */
    public List<UUID> findLocalFollowerIds(URI followedUri) {
        return jdbc.sql("""
                        SELECT f.follower_id
                        FROM follow f
                        JOIN actor a ON a.id = f.follower_id
                        JOIN actor followed ON followed.id = f.followed_id
                        WHERE followed.uri = :followedUri AND f.state = 'accepted' AND a.is_local
                          AND %s
                        """.formatted(ActorSql.active("a")))
                .param("followedUri", followedUri.toString())
                .query((rs, _) -> rs.getObject(1, UUID.class))
                .list();
    }

    /**
     * Like {@link #findFollowerInboxes}, leaving out followers who started following after this time. A newer {@code Follow}
     * from a follower updates the same row and keeps {@code created_at}, so that's when they started following. A request
     * that waited for approval starts then, rather than when it was made.
     */
    public List<URI> findFollowerInboxesAsOf(UUID followedId, Instant time) {
        return jdbc.sql("""
                        SELECT DISTINCT COALESCE(a.shared_inbox_uri, a.inbox_uri)
                        FROM follow f JOIN actor a ON a.id = f.follower_id
                        WHERE f.followed_id = :followedId AND f.state = 'accepted' AND NOT a.is_local
                          AND f.created_at <= :time
                        """)
                .param("followedId", followedId)
                .param("time", time(time))
                .query((rs, _) -> URI.create(rs.getString(1)))
                .list();
    }

    /**
     * @param time leave out followers who started following after this, as {@link #findFollowerInboxesAsOf} does, or null
     *             for every current follower
     * @return the remote actors with an accepted follow of an account
     */
    public List<UUID> findRemoteFollowerIds(UUID followedId, @Nullable Instant time) {
        var sql = """
                SELECT f.follower_id
                FROM follow f JOIN actor a ON a.id = f.follower_id
                WHERE f.followed_id = :followedId AND f.state = 'accepted' AND NOT a.is_local
                """;
        if (time == null) {
            return jdbc.sql(sql).param("followedId", followedId).query((rs, _) -> rs.getObject(1, UUID.class)).list();
        }
        return jdbc.sql(sql + " AND f.created_at <= :time")
                .param("followedId", followedId)
                .param("time", time(time))
                .query((rs, _) -> rs.getObject(1, UUID.class))
                .list();
    }

    /**
     * @return who each removed follow was of
     */
    public List<UUID> deleteByActivity(UUID followerId, String activityUri) {
        return jdbc.sql("DELETE FROM follow WHERE follower_id = :followerId AND activity_uri = :activityUri RETURNING followed_id")
                .param("followerId", followerId)
                .param("activityUri", activityUri)
                .query((rs, _) -> rs.getObject(1, UUID.class))
                .list();
    }

    /**
     * @return whether a follow was removed
     */
    public boolean deleteByActivity(UUID followerId, UUID followedId, String activityUri) {
        return jdbc.sql("""
                        DELETE FROM follow
                        WHERE follower_id = :followerId AND followed_id = :followedId AND activity_uri = :activityUri
                        """)
                .param("followerId", followerId)
                .param("followedId", followedId)
                .param("activityUri", activityUri)
                .update() > 0;
    }

    /**
     * @return the activity behind the removed follow, if one was removed
     */
    public Optional<String> deleteByPair(UUID followerId, UUID followedId, Instant arrivedBy) {
        return jdbc.sql("""
                        DELETE FROM follow
                        WHERE follower_id = :followerId AND followed_id = :followedId AND activity_at <= :arrivedBy
                        RETURNING activity_uri
                        """)
                .param("followerId", followerId)
                .param("followedId", followedId)
                .param("arrivedBy", time(arrivedBy))
                .query(String.class)
                .optional();
    }

    /**
     * @param after only return IDs that sort after this one, in PostgreSQL's order
     * @return the IDs of remote actors on a domain, in order
     */
    public List<UUID> findRemoteActorIds(String domain, UUID after, int limit) {
        return jdbc.sql("""
                        SELECT id FROM actor
                        WHERE %s AND NOT is_local AND id > :after
                        ORDER BY id
                        LIMIT :limit
                        """.formatted(ActorSql.onDomain("actor", "domain")))
                .param("domain", domain)
                .param("after", after)
                .param("limit", limit)
                .query((rs, _) -> rs.getObject(1, UUID.class))
                .list();
    }

    public void deleteForActors(Collection<UUID> actorIds) {
        jdbc.sql("DELETE FROM follow WHERE follower_id IN (:ids) OR followed_id IN (:ids)")
                .param("ids", actorIds)
                .update();
    }

    public boolean isUndone(String activityUri, String followerUri) {
        return jdbc.sql("""
                        SELECT EXISTS (
                            SELECT 1 FROM undone_follow
                            WHERE md5(activity_uri) = md5(:activityUri) AND md5(follower_uri) = md5(:followerUri)
                              AND activity_uri = :activityUri AND follower_uri = :followerUri
                        )
                        """)
                .param("activityUri", activityUri)
                .param("followerUri", followerUri)
                .query(Boolean.class)
                .single();
    }

    public void markUndone(String activityUri, String followerUri, Instant undoneAt) {
        jdbc.sql("""
                        INSERT INTO undone_follow (activity_uri, follower_uri, undone_at)
                        VALUES (:activityUri, :followerUri, :undoneAt)
                        ON CONFLICT (md5(activity_uri), md5(follower_uri))
                        DO UPDATE SET undone_at = GREATEST(undone_follow.undone_at, EXCLUDED.undone_at)
                        """)
                .param("activityUri", activityUri)
                .param("followerUri", followerUri)
                .param("undoneAt", time(undoneAt))
                .update();
    }

    /**
     * @return whether an {@code Undo} covers an activity for these two actors that arrived at this time
     */
    public boolean isPairUndone(String followerUri, UUID followedId, Instant activityAt) {
        return jdbc.sql("""
                        SELECT EXISTS (
                            SELECT 1 FROM undone_follow_pair
                            WHERE md5(follower_uri) = md5(:followerUri) AND followed_id = :followedId
                              AND follower_uri = :followerUri AND undone_at >= :activityAt
                        )
                        """)
                .param("followerUri", followerUri)
                .param("followedId", followedId)
                .param("activityAt", time(activityAt))
                .query(Boolean.class)
                .single();
    }

    public void markPairUndone(String followerUri, UUID followedId, Instant undoneAt) {
        jdbc.sql("""
                        INSERT INTO undone_follow_pair (follower_uri, followed_id, undone_at)
                        VALUES (:followerUri, :followedId, :undoneAt)
                        ON CONFLICT (md5(follower_uri), followed_id)
                        DO UPDATE SET undone_at = GREATEST(undone_follow_pair.undone_at, EXCLUDED.undone_at)
                        """)
                .param("followerUri", followerUri)
                .param("followedId", followedId)
                .param("undoneAt", time(undoneAt))
                .update();
    }

    private static OffsetDateTime time(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }

    /**
     * @param accepted whether the follow is accepted, rather than waiting for an answer
     */
    public record Row(UUID followedId, @Nullable String activityUri, Instant activityAt, boolean accepted, UUID id) {
    }

    /**
     * @param accepted  whether the follow is accepted, rather than waiting for an answer
     * @param languages the languages the follower limits the followed account's statuses to, or empty for every one
     */
    public record Pair(
            UUID followerId, UUID followedId, boolean accepted, boolean showReblogs, boolean notifies, List<String> languages) {
    }
}
