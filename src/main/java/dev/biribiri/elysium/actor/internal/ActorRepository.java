package dev.biribiri.elysium.actor.internal;

import dev.biribiri.elysium.actor.AccountFilter;
import dev.biribiri.elysium.actor.Actor;
import dev.biribiri.elysium.actor.EndorsementVisibility;
import dev.biribiri.elysium.actor.ActorSql;
import dev.biribiri.elysium.actor.ProofPublicKeys;
import dev.biribiri.elysium.actor.RemoteActorProfile;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.SimplePropertyRowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Local and remote actors. The {@code findLocal} methods only find active ones, and the {@code findAnyLocal} methods
 * find them in any state.
 */
@Repository
public class ActorRepository {

    private static final String COLUMNS = """
            actor.id, actor.uri, actor.username, actor.domain, actor.inbox_uri, actor.outbox_uri, actor.shared_inbox_uri,
            actor.public_key_pem, actor.created_at, actor.updated_at, actor.suspended_at, actor.deleted_at, actor.webfinger
            """;

    private static final String ACTIVE = "actor.suspended_at IS NULL AND actor.deleted_at IS NULL";

    /**
     * Local actors that are neither suspended nor deleted. This is what nearly everything should use, so that something new
     * can't serve a suspended account by forgetting to check.
     */
    private static final String SELECT_ACTIVE_LOCAL = "SELECT " + COLUMNS + """
            FROM actor
            JOIN local_account ON local_account.actor_id = actor.id
            WHERE
            """ + " " + ACTIVE + " AND ";

    /**
     * Local actors in any state. A row in {@code local_account} isn't needed, because one that was deleted long enough ago
     * has lost it.
     */
    private static final String SELECT_ANY_LOCAL = "SELECT " + COLUMNS + "FROM actor WHERE is_local AND ";

    // Public endpoints run this on every request, so blocks are checked once per domain rather than once per actor. A
    // domain known only from suspended or deleted actors isn't listed, since those accounts are hidden everywhere else.
    private static final String SELECT_PEER_DOMAINS = "SELECT peer.domain FROM (SELECT DISTINCT actor.domain FROM actor "
            + "WHERE NOT actor.is_local AND " + ActorSql.active("actor") + ") AS peer WHERE "
            + ActorSql.domainNotSuspended("peer.domain");

    private static final RowMapper<Actor> ACTOR = new SimplePropertyRowMapper<>(Actor.class);

    private final JdbcClient jdbc;

    ActorRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Actor> findLocal(String username, String domain) {
        return jdbc.sql(SELECT_ACTIVE_LOCAL + "lower(username) = lower(:username) AND domain = :domain AND is_local")
                .param("username", username)
                .param("domain", domain)
                .query(ACTOR)
                .optional();
    }

    public Optional<Actor> findLocalByUri(URI uri) {
        return jdbc.sql(SELECT_ACTIVE_LOCAL + "uri = :uri")
                .param("uri", uri.toString())
                .query(ACTOR)
                .optional();
    }

    public Optional<Actor> findAnyLocal(String username, String domain) {
        return jdbc.sql(SELECT_ANY_LOCAL + "lower(username) = lower(:username) AND domain = :domain")
                .param("username", username)
                .param("domain", domain)
                .query(ACTOR)
                .optional();
    }

    public Optional<Actor> findAnyLocalByUri(URI uri) {
        return jdbc.sql(SELECT_ANY_LOCAL + "uri = :uri").param("uri", uri.toString()).query(ACTOR).optional();
    }

    public Optional<Actor> findAnyLocalById(UUID id) {
        return jdbc.sql(SELECT_ANY_LOCAL + "id = :id").param("id", id).query(ACTOR).optional();
    }

    /**
     * Finds a local or remote actor in any state.
     */
    public Optional<Actor> findById(UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + "FROM actor WHERE id = :id").param("id", id).query(ACTOR).optional();
    }

    public boolean isInactive(URI uri) {
        return jdbc.sql("""
                        SELECT EXISTS (
                            SELECT 1 FROM actor WHERE uri = :uri AND (suspended_at IS NOT NULL OR deleted_at IS NOT NULL)
                        )
                        """)
                .param("uri", uri.toString())
                .query(Boolean.class)
                .single();
    }

    /**
     * Finds which of these inboxes only suspended actors use, counting an actor whose address is on a suspended domain as
     * suspended. Some servers give all of their actors the same inbox, so one that an active actor also uses doesn't count.
     */
    public List<String> findSuspendedInboxes(Collection<String> inboxes) {
        if (inboxes.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("""
                        SELECT DISTINCT s.inbox_uri FROM actor s
                        WHERE (s.suspended_at IS NOT NULL OR NOT %1$s)
                          AND s.inbox_uri IN (:inboxes)
                          AND NOT EXISTS (
                              SELECT 1 FROM actor o
                              WHERE o.suspended_at IS NULL
                                AND o.deleted_at IS NULL
                                AND %2$s
                                AND (o.inbox_uri = s.inbox_uri OR o.shared_inbox_uri = s.inbox_uri))
                        """.formatted(ActorSql.serverNotSuspended("s"), ActorSql.serverNotSuspended("o")))
                .param("inboxes", inboxes)
                .query((rs, _) -> rs.getString(1))
                .list();
    }

    /**
     * Starts or stops rejecting a remote actor's attachments.
     *
     * @return whether that changed anything, which it doesn't for a local or deleted actor, or one already set this way
     */
    public boolean setMediaRejected(UUID id, boolean rejected) {
        return jdbc.sql("""
                        UPDATE actor SET media_rejected_at = CASE WHEN :rejected THEN now() END
                        WHERE id = :id AND NOT is_local AND deleted_at IS NULL
                            AND (media_rejected_at IS NOT NULL) <> :rejected
                        """)
                .param("id", id)
                .param("rejected", rejected)
                .update() == 1;
    }

    /**
     * Starts or stops an admin's limit on an actor.
     *
     * @return whether that changed anything, which it doesn't for a deleted actor, or one already set this way
     */
    public boolean setLimited(UUID id, boolean limited) {
        return jdbc.sql("""
                        UPDATE actor SET limited_at = CASE WHEN :limited THEN now() END
                        WHERE id = :id AND deleted_at IS NULL AND (limited_at IS NOT NULL) <> :limited
                        """)
                .param("id", id)
                .param("limited", limited)
                .update() == 1;
    }

    /**
     * Starts or stops an admin's marking of an actor's media as sensitive.
     *
     * @return whether that changed anything, which it doesn't for a deleted actor, or one already set this way
     */
    public boolean setSensitized(UUID id, boolean sensitized) {
        return jdbc.sql("""
                        UPDATE actor SET sensitized_at = CASE WHEN :sensitized THEN now() END
                        WHERE id = :id AND deleted_at IS NULL AND (sensitized_at IS NOT NULL) <> :sensitized
                        """)
                .param("id", id)
                .param("sensitized", sensitized)
                .update() == 1;
    }

    /**
     * @return those of these actors whose media an admin has marked sensitive
     */
    public Set<UUID> sensitizedAmong(Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return Set.of();
        }
        return Set.copyOf(jdbc.sql("SELECT id FROM actor WHERE id IN (:ids) AND sensitized_at IS NOT NULL")
                .param("ids", ids)
                .query((rs, _) -> rs.getObject(1, UUID.class))
                .list());
    }

    /**
     * @param byServer whether a limit on an actor's server counts, rather than only an admin's limit on the actor
     * @return those of these actors that are limited
     */
    public Set<UUID> limitedAmong(Collection<UUID> ids, boolean byServer) {
        if (ids.isEmpty()) {
            return Set.of();
        }
        var condition = byServer ? ActorSql.limited("actor") : "actor.limited_at IS NOT NULL";
        return Set.copyOf(jdbc.sql("SELECT id FROM actor WHERE id IN (:ids) AND " + condition)
                .param("ids", ids)
                .query((rs, _) -> rs.getObject(1, UUID.class))
                .list());
    }

    /**
     * @return those of these actors whose attachments are rejected
     */
    public Set<UUID> mediaRejectedAmong(Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return Set.of();
        }
        return Set.copyOf(jdbc.sql("SELECT id FROM actor WHERE id IN (:ids) AND media_rejected_at IS NOT NULL")
                .param("ids", ids)
                .query((rs, _) -> rs.getObject(1, UUID.class))
                .list());
    }

    /**
     * @return when it was suspended, or empty if there's nothing to do, because it doesn't exist, it's already suspended, or
     * it's been deleted
     */
    public Optional<Instant> markSuspended(UUID id) {
        return jdbc.sql("""
                        UPDATE actor SET suspended_at = now()
                        WHERE id = :id AND suspended_at IS NULL AND deleted_at IS NULL
                        RETURNING suspended_at
                        """)
                .param("id", id)
                .query(Instant.class)
                .optional();
    }

    /**
     * @return when its suspension ended, or empty if it isn't suspended
     */
    public Optional<Instant> markUnsuspended(UUID id) {
        return jdbc.sql("""
                        UPDATE actor SET suspended_at = NULL
                        WHERE id = :id AND suspended_at IS NOT NULL AND deleted_at IS NULL
                        RETURNING now() AS at
                        """)
                .param("id", id)
                .query(Instant.class)
                .optional();
    }

    /**
     * @return whether this deleted it, which it won't have if it isn't local, or was deleted already
     */
    public boolean markDeleted(UUID id) {
        return jdbc.sql("UPDATE actor SET deleted_at = now() WHERE id = :id AND is_local AND deleted_at IS NULL")
                .param("id", id)
                .update() > 0;
    }

    /**
     * Its key goes straight away, since nothing here signs as a remote actor.
     *
     * @return whether this deleted it, which it won't have if it's local, or was deleted already
     */
    public boolean markRemoteDeleted(UUID id) {
        return jdbc.sql("""
                        UPDATE actor SET deleted_at = now(), public_key_pem = NULL
                        WHERE id = :id AND NOT is_local AND deleted_at IS NULL
                        """)
                .param("id", id)
                .update() > 0;
    }

    /**
     * @return the domain of every remote actor, and of every remote actor's verified address
     */
    public List<String> findRemoteDomains() {
        return jdbc.sql("SELECT domain FROM actor WHERE NOT is_local UNION SELECT " + ActorSql.addressDomain("actor")
                        + " FROM actor WHERE NOT is_local AND webfinger IS NOT NULL")
                .query((rs, _) -> rs.getString(1))
                .list();
    }

    public List<String> findPeerDomains() {
        return jdbc.sql(SELECT_PEER_DOMAINS + " ORDER BY peer.domain")
                .query((rs, _) -> rs.getString(1))
                .list();
    }

    public long countPeerDomains() {
        return jdbc.sql("SELECT count(*) FROM (" + SELECT_PEER_DOMAINS + ") AS peers")
                .query(Long.class)
                .single();
    }

    /**
     * Removes the keys of actors deleted before this time. Nothing is left that could sign as them, and the row only reserves
     * the username and URI from then on.
     */
    @Transactional
    public void removeKeysOfDeleted(Instant before) {
        var time = before.atOffset(ZoneOffset.UTC);
        jdbc.sql("""
                        DELETE FROM local_account USING actor
                        WHERE local_account.actor_id = actor.id AND actor.deleted_at < :before
                        """)
                .param("before", time)
                .update();
        jdbc.sql("UPDATE actor SET public_key_pem = NULL WHERE deleted_at < :before AND public_key_pem IS NOT NULL")
                .param("before", time)
                .update();
    }

    public List<Actor> list(AccountFilter filter) {
        var sql = new StringBuilder("SELECT ").append(COLUMNS).append("FROM actor WHERE deleted_at IS NULL");
        var parameters = new HashMap<String, Object>();
        if (filter.local() != null) {
            sql.append(filter.local() ? " AND is_local" : " AND NOT is_local");
        }
        if (filter.suspendedOnly()) {
            sql.append(" AND suspended_at IS NOT NULL");
        }
        if (filter.usernamePrefix() != null) {
            sql.append(" AND ").append(ActorSql.usernameStartsWith("actor", "prefix"));
            parameters.put("prefix", ActorSql.usernamePrefixPattern(filter.usernamePrefix()));
        }
        if (filter.domain() != null) {
            sql.append(" AND lower(domain) = :domain");
            parameters.put("domain", filter.domain().toLowerCase(Locale.ROOT));
        }
        if (filter.maxId() != null) {
            sql.append(" AND id < :maxId");
            parameters.put("maxId", filter.maxId());
        }
        // Predicates are only added when needed, because PostgreSQL can't determine the type of a null parameter.
        var ascending = filter.minId() != null;
        if (ascending) {
            sql.append(" AND id > :minId");
            parameters.put("minId", filter.minId());
        } else if (filter.sinceId() != null) {
            sql.append(" AND id > :sinceId");
            parameters.put("sinceId", filter.sinceId());
        }
        sql.append(ascending ? " ORDER BY id ASC" : " ORDER BY id DESC").append(" LIMIT :limit");
        parameters.put("limit", filter.limit());
        var found = jdbc.sql(sql.toString()).params(parameters).query(ACTOR).list();
        return ascending ? found.reversed() : found;
    }

    /**
     * In the order {@link #list} uses, so that a search pages through the same matches an admin sees.
     */
    public List<Actor> findActiveByUsernamePrefix(String prefix, int limit, int offset) {
        return jdbc.sql("SELECT " + COLUMNS + "FROM actor WHERE " + ActorSql.active("actor") + " AND "
                        + ActorSql.usernameStartsWith("actor", "prefix") + " ORDER BY id DESC LIMIT :limit OFFSET :offset")
                .param("prefix", ActorSql.usernamePrefixPattern(prefix))
                .param("limit", limit)
                .param("offset", offset)
                .query(ACTOR)
                .list();
    }

    public Optional<Actor> findByUri(URI uri) {
        return jdbc.sql("SELECT " + COLUMNS + "FROM actor WHERE uri = :uri")
                .param("uri", uri.toString())
                .query(ACTOR)
                .optional();
    }

    /**
     * Finds local and remote actors in any state. Takes the URIs as one array, as {@link #findLocalByUris} does.
     */
    public List<Actor> findByUris(Collection<String> uris) {
        if (uris.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("SELECT " + COLUMNS + "FROM actor WHERE uri = ANY(:uris)")
                .param("uris", uris.toArray(String[]::new))
                .query(ACTOR)
                .list();
    }

    /**
     * Inserts an actor from another server, or replaces what's stored about it. Only the URI identifies it, so another actor
     * on that server can have the same username. A suspended or deleted actor is left as it is, so that a fetch that was
     * running when it was suspended or deleted can't put back the key and inboxes that were removed with it.
     *
     * @return the stored actor, which is the one already stored if it's suspended or deleted
     */
    public Actor upsertRemote(RemoteActorProfile profile) {
        var written = jdbc.sql("""
                        INSERT INTO actor (id, uri, username, domain, inbox_uri, outbox_uri, shared_inbox_uri, public_key_pem,
                                           followers_uri, featured_uri, featured_tags_uri, webfinger)
                        VALUES (:id, :uri, :username, :domain, :inboxUri, :outboxUri, :sharedInboxUri, :publicKeyPem,
                                :followersUri, :featuredUri, :featuredTagsUri, :webfinger)
                        ON CONFLICT (uri) DO UPDATE SET
                            username = EXCLUDED.username,
                            inbox_uri = EXCLUDED.inbox_uri,
                            outbox_uri = EXCLUDED.outbox_uri,
                            shared_inbox_uri = EXCLUDED.shared_inbox_uri,
                            public_key_pem = EXCLUDED.public_key_pem,
                            followers_uri = EXCLUDED.followers_uri,
                            featured_uri = EXCLUDED.featured_uri,
                            featured_tags_uri = EXCLUDED.featured_tags_uri,
                            webfinger = EXCLUDED.webfinger,
                            updated_at = now()
                        WHERE actor.suspended_at IS NULL AND actor.deleted_at IS NULL
                        RETURNING\s""" + COLUMNS)
                .param("id", UUID.randomUUID())
                .param("uri", profile.uri().toString())
                .param("username", profile.username())
                .param("domain", profile.domain())
                .param("inboxUri", profile.inboxUri().toString())
                .param("outboxUri", text(profile.outboxUri()), Types.VARCHAR)
                .param("sharedInboxUri", text(profile.sharedInboxUri()), Types.VARCHAR)
                .param("publicKeyPem", profile.publicKeyPem(), Types.VARCHAR)
                .param("followersUri", text(profile.followersUri()), Types.VARCHAR)
                .param("featuredUri", text(profile.featuredUri()), Types.VARCHAR)
                .param("featuredTagsUri", text(profile.featuredTagsUri()), Types.VARCHAR)
                .param("webfinger", profile.webfinger(), Types.VARCHAR)
                .query(ACTOR)
                .optional();
        written.ifPresent(actor -> {
            if (actor.webfinger() != null) {
                forgetWebfinger(actor.webfinger(), actor.id());
            }
        });
        return written.or(() -> findByUri(profile.uri())).orElseThrow();
    }

    /**
     * Clears an address from the remote actors other than its holder, which had it before it was reassigned.
     */
    public void forgetWebfinger(String address, UUID holder) {
        jdbc.sql("""
                        UPDATE actor SET webfinger = NULL
                        WHERE NOT is_local AND lower(webfinger) = lower(:address) AND id <> :holder
                        """)
                .param("address", address)
                .param("holder", holder)
                .update();
    }

    /**
     * @return a remote actor's followers collection, if it has one stored
     */
    public Optional<URI> findFollowersUri(URI actor) {
        return jdbc.sql("SELECT followers_uri FROM actor WHERE uri = :uri AND NOT is_local AND followers_uri IS NOT NULL")
                .param("uri", actor.toString())
                .query(URI.class)
                .optional();
    }

    /**
     * @return a remote actor's featured collection, if it has one stored
     */
    public Optional<URI> findFeaturedUri(UUID actorId) {
        return jdbc.sql("SELECT featured_uri FROM actor WHERE id = :id AND NOT is_local AND featured_uri IS NOT NULL")
                .param("id", actorId)
                .query(URI.class)
                .optional();
    }

    /**
     * @return a remote actor's featured tags collection, if it has one stored
     */
    public Optional<URI> findFeaturedTagsUri(UUID actorId) {
        return jdbc.sql("SELECT featured_tags_uri FROM actor WHERE id = :id AND NOT is_local AND featured_tags_uri IS NOT NULL")
                .param("id", actorId)
                .query(URI.class)
                .optional();
    }

    private static @Nullable String text(@Nullable URI uri) {
        return uri == null ? null : uri.toString();
    }

    public Optional<Actor> findLocalById(UUID id) {
        return jdbc.sql(SELECT_ACTIVE_LOCAL + "id = :id")
                .param("id", id)
                .query(ACTOR)
                .optional();
    }

    public List<Actor> findLocalByIds(Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return jdbc.sql(SELECT_ACTIVE_LOCAL + "id IN (:ids)").param("ids", ids).query(ACTOR).list();
    }

    /**
     * Takes the URIs as one array, since they can come from another server, and there can be more than a query can have
     * parameters.
     */
    public List<Actor> findLocalByUris(Collection<String> uris) {
        if (uris.isEmpty()) {
            return List.of();
        }
        return jdbc.sql(SELECT_ACTIVE_LOCAL + "uri = ANY(:uris)")
                .param("uris", uris.toArray(String[]::new))
                .query(ACTOR)
                .list();
    }

    /**
     * Finds the remote actor with this address, preferring an active one, and then a verified WebFinger address. A
     * server can reassign an address while a copy of its previous holder is still stored, so the most recent copy wins
     * among equally verified ones.
     *
     * @param domain in lowercase, as remote actors' domains are stored, so that the domain's index is used
     */
    public Optional<Actor> findRemoteByAcct(String username, String domain) {
        return jdbc.sql("SELECT " + COLUMNS + """
                        FROM actor
                        WHERE NOT is_local AND %s AND %s
                          AND (lower(webfinger) = lower(:address)
                               OR (domain = :domain AND lower(username) = lower(:username)))
                        ORDER BY (%s) DESC, (lower(webfinger) IS NOT DISTINCT FROM lower(:address)) DESC, updated_at DESC
                        LIMIT 1
                        """.formatted(ActorSql.serverNotSuspended("actor"), ActorSql.domainNotSuspended(":domain"),
                        ActorSql.active("actor")))
                .param("address", username + "@" + domain)
                .param("username", username)
                .param("domain", domain)
                .query(ACTOR)
                .optional();
    }

    /**
     * Finds local and remote actors in any state.
     */
    public List<Actor> findByIds(Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("SELECT " + COLUMNS + " FROM actor WHERE id IN (:ids)").param("ids", ids).query(ACTOR).list();
    }

    /**
     * @return the local accounts among these that hide what's in their followers and following collections
     */
    public List<UUID> findHidingCollections(Collection<UUID> actorIds) {
        if (actorIds.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("SELECT actor_id FROM local_account WHERE hide_collections AND actor_id IN (:ids)")
                .param("ids", actorIds)
                .query((rs, _) -> rs.getObject(1, UUID.class))
                .list();
    }

    /**
     * @return whether the account exists to be changed
     */
    public boolean setHidesCollections(UUID actorId, boolean hide) {
        return jdbc.sql("UPDATE local_account SET hide_collections = :hide WHERE actor_id = :actorId")
                .param("hide", hide)
                .param("actorId", actorId)
                .update() > 0;
    }

    /**
     * @return empty if there's no such local account
     */
    public Optional<EndorsementVisibility> findEndorsementVisibility(UUID actorId) {
        return jdbc.sql("SELECT endorsement_visibility FROM local_account WHERE actor_id = :actorId")
                .param("actorId", actorId)
                .query((rs, _) -> EndorsementVisibility.fromValue(rs.getString(1)).orElseThrow())
                .optional();
    }

    /**
     * @return whether the account exists to be changed
     */
    public boolean setEndorsementVisibility(UUID actorId, EndorsementVisibility visibility) {
        return jdbc.sql("UPDATE local_account SET endorsement_visibility = :visibility WHERE actor_id = :actorId")
                .param("visibility", visibility.value())
                .param("actorId", actorId)
                .update() > 0;
    }

    /**
     * Reads an actor's private key. Actor queries leave this column out, so the key can't end up in an {@link Actor}.
     */
    public Optional<String> findPrivateKeyPem(UUID actorId) {
        return jdbc.sql("SELECT private_key_pem FROM local_account WHERE actor_id = :actorId")
                .param("actorId", actorId)
                .query(String.class)
                .optional();
    }

    public Optional<ProofPublicKeys> findProofPublicKeys(UUID actorId) {
        return jdbc.sql("""
                        SELECT ed25519_public_key_pem, mldsa44_public_key_pem FROM local_account WHERE actor_id = :actorId
                        """)
                .param("actorId", actorId)
                .query((row, n) -> new ProofPublicKeys(
                        row.getString("ed25519_public_key_pem"), row.getString("mldsa44_public_key_pem")))
                .optional();
    }

    /**
     * Reads the private key an actor signs integrity proofs with, which actor queries also leave out.
     */
    public Optional<String> findEd25519PrivateKeyPem(UUID actorId) {
        return jdbc.sql("SELECT ed25519_private_key_pem FROM local_account WHERE actor_id = :actorId")
                .param("actorId", actorId)
                .query(String.class)
                .optional();
    }

    /**
     * Reads the private key an actor signs {@code mldsa44-jcs-2024} integrity proofs with.
     */
    public Optional<String> findMlDsa44PrivateKeyPem(UUID actorId) {
        return jdbc.sql("SELECT mldsa44_private_key_pem FROM local_account WHERE actor_id = :actorId")
                .param("actorId", actorId)
                .query(String.class)
                .optional();
    }

    /**
     * Counts the accounts that the public can see.
     */
    public long countLocal() {
        return jdbc.sql("""
                        SELECT count(*) FROM local_account
                        JOIN actor ON actor.id = local_account.actor_id
                        WHERE\s""" + ACTIVE)
                .query(Long.class)
                .single();
    }

    /**
     * Counts the accounts that exist, which includes suspended ones, because they can come back.
     */
    public long countExistingLocal() {
        return jdbc.sql("""
                        SELECT count(*) FROM local_account
                        JOIN actor ON actor.id = local_account.actor_id
                        WHERE actor.deleted_at IS NULL
                        """)
                .query(Long.class)
                .single();
    }

    /**
     * @return how many of the accounts that still exist were created in each week since {@code since}, keyed by the Monday
     * the week starts on, in UTC
     */
    public Map<LocalDate, Long> countLocalCreatedByWeek(LocalDate since) {
        var weeks = new HashMap<LocalDate, Long>();
        jdbc.sql("""
                        SELECT date_trunc('week', local_account.created_at AT TIME ZONE 'UTC')::date AS week,
                               count(*) AS accounts
                        FROM local_account
                        JOIN actor ON actor.id = local_account.actor_id
                        WHERE actor.deleted_at IS NULL AND local_account.created_at >= :since
                        GROUP BY week
                        """)
                .param("since", since.atStartOfDay().atOffset(ZoneOffset.UTC))
                .query(rs -> {
                    weeks.put(rs.getObject("week", LocalDate.class), rs.getLong("accounts"));
                });
        return weeks;
    }

    public boolean hasLocalAccounts() {
        return jdbc.sql("""
                        SELECT EXISTS (
                            SELECT 1 FROM local_account
                            JOIN actor ON actor.id = local_account.actor_id
                            WHERE actor.deleted_at IS NULL)
                        """)
                .query(Boolean.class)
                .single();
    }

    /**
     * Inserts a local actor unless one with the same identity already exists.
     *
     * @return whether the actor was created
     */
    @Transactional
    public boolean createLocalIfAbsent(
            Actor actor, String privateKeyPem, Ed25519Keys ed25519, MlDsa44Keys mlDsa44) {
        var inserted = jdbc.sql("""
                        INSERT INTO actor (id, uri, username, domain, inbox_uri, outbox_uri, shared_inbox_uri,
                                           public_key_pem, created_at, updated_at, is_local)
                        VALUES (:id, :uri, :username, :domain, :inboxUri, :outboxUri, :sharedInboxUri, :publicKeyPem,
                                :createdAt, :updatedAt, TRUE)
                        ON CONFLICT DO NOTHING
                        """)
                .param("id", actor.id())
                .param("uri", actor.uri().toString())
                .param("username", actor.username())
                .param("domain", actor.domain())
                .param("inboxUri", actor.inboxUri().toString())
                .param("outboxUri", Objects.requireNonNull(actor.outboxUri(), "A local actor has an outbox").toString())
                .param("sharedInboxUri", actor.sharedInboxUri() == null ? null : actor.sharedInboxUri().toString(),
                        java.sql.Types.VARCHAR)
                .param("publicKeyPem", actor.publicKeyPem())
                .param("createdAt", actor.createdAt().atOffset(ZoneOffset.UTC))
                .param("updatedAt", actor.updatedAt().atOffset(ZoneOffset.UTC))
                .update();
        if (inserted == 0) {
            return false;
        }
        jdbc.sql("""
                        INSERT INTO local_account (actor_id, private_key_pem, ed25519_public_key_pem, ed25519_private_key_pem,
                                                   mldsa44_public_key_pem, mldsa44_private_key_pem)
                        VALUES (:actorId, :privateKeyPem, :ed25519PublicKeyPem, :ed25519PrivateKeyPem,
                                :mlDsa44PublicKeyPem, :mlDsa44PrivateKeyPem)
                        """)
                .param("actorId", actor.id())
                .param("privateKeyPem", privateKeyPem)
                .param("ed25519PublicKeyPem", ed25519.publicKeyPem())
                .param("ed25519PrivateKeyPem", ed25519.privateKeyPem())
                .param("mlDsa44PublicKeyPem", mlDsa44.publicKeyPem())
                .param("mlDsa44PrivateKeyPem", mlDsa44.privateKeyPem())
                .update();
        return true;
    }
}
