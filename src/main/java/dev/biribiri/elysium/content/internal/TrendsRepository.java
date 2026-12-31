package dev.biribiri.elysium.content.internal;

import dev.biribiri.elysium.actor.ActorSql;
import dev.biribiri.elysium.content.Status;
import dev.biribiri.elysium.content.StatusSql;
import dev.biribiri.elysium.content.TagDay;
import dev.biribiri.elysium.content.Trends;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Reads current activity so edits, moderation, and removed interactions take effect on the next request. */
@Repository
public class TrendsRepository {

    private static final int HISTORY_DAYS = 7;
    private static final int RECENT_HOURS = 48;
    /** How many accounts have to share a tag or link recently for it to rank. */
    private static final int MIN_SHARERS = 2;
    private static final String PUBLIC_ORIGINAL = "s.visibility = 'public' AND s.reblog_of_id IS NULL"
            + StatusSql.NOT_LOCAL_ONLY;
    /** Links in sensitive or spoilered posts don't count, nor do those posts themselves. */
    private static final String WITHOUT_WARNING = PUBLIC_ORIGINAL + " AND NOT s.sensitive AND s.spoiler_text = ''";
    /** Limited accounts' posts don't trend, as on Mastodon. */
    private static final String AUTHOR_ELIGIBLE = " AND " + ActorSql.serverNotSuspended("author") + StatusSql.NOT_LIMITED;
    /** Which statuses, and of which authors, count as uses of a tag. */
    static final String TAG_USE = PUBLIC_ORIGINAL + AUTHOR_ELIGIBLE;
    private static final Shared TAGS = new Shared("status_tag", "name", PUBLIC_ORIGINAL, "tag_trend_review");
    private static final Shared LINKS = new Shared("status_link", "url", WITHOUT_WARNING, "link_trend_review");

    private final JdbcClient jdbc;
    private final StatusRepository statuses;

    TrendsRepository(JdbcClient jdbc, StatusRepository statuses) {
        this.jdbc = jdbc;
        this.statuses = statuses;
    }

    /**
     * Which items a ranking keeps, by the decisions admins have made about them.
     */
    public enum Listing {
        /** Everything that isn't rejected. */
        NOT_REJECTED("(review.trendable IS NULL OR review.trendable)"),
        /** Only what's approved. */
        APPROVED("review.trendable"),
        /** Everything, for admins to review. */
        ALL("TRUE");

        private final String condition;

        Listing(String condition) {
            this.condition = condition;
        }
    }

    public List<Trends.Reviewed<Trends.Sharing>> tags(Listing listing, Optional<UUID> viewer, int limit, int offset) {
        return shares(TAGS, listing, viewer, limit, offset);
    }

    public List<Trends.Reviewed<Trends.Sharing>> links(Listing listing, Optional<UUID> viewer, int limit, int offset) {
        return shares(LINKS, listing, viewer, limit, offset);
    }

    /**
     * Whether {@link #links} would rank the link for no one in particular, on any page.
     */
    public boolean isLinkTrending(Listing listing, String url) {
        var now = OffsetDateTime.now(ZoneOffset.UTC);
        return jdbc.sql("""
                        SELECT count(DISTINCT s.actor_id) >= %d
                        %s JOIN status_link t ON t.status_id = s.id
                        LEFT JOIN link_trend_review review ON review.url = t.url
                        WHERE t.url = :url AND %s AND s.published_at >= :recent AND s.published_at <= :now %s AND %s
                        """.formatted(MIN_SHARERS, StatusSql.FROM_ACTIVE, LINKS.eligible(), AUTHOR_ELIGIBLE,
                        listing.condition))
                .param("url", url).param("now", now).param("recent", now.minusHours(RECENT_HOURS))
                .query(Boolean.class)
                .single();
    }

    /**
     * A tag's or link's week of history, which counts what ranking would, for one whether it ranks or not.
     */
    public Trends.Sharing tag(String name) {
        return history(TAGS, name);
    }

    public Trends.Sharing link(String url) {
        return history(LINKS, url);
    }

    public void reviewTag(String name, boolean trendable) {
        review(TAGS, name, trendable);
    }

    public void reviewLink(String url, boolean trendable) {
        review(LINKS, url, trendable);
    }

    /**
     * Only a public original status can be reviewed, since no other kind can trend.
     *
     * @return whether there was one to review
     */
    public boolean reviewStatus(UUID id, boolean trendable) {
        return jdbc.sql("""
                        INSERT INTO status_trend_review (status_id, trendable, reviewed_at)
                        SELECT s.id, :trendable, now() %s WHERE s.id = :id AND %s
                        ON CONFLICT (status_id) DO UPDATE
                        SET trendable = EXCLUDED.trendable, reviewed_at = EXCLUDED.reviewed_at
                        """.formatted(StatusSql.FROM_ACTIVE, PUBLIC_ORIGINAL))
                .param("id", id).param("trendable", trendable).update() > 0;
    }

    private void review(Shared shared, String item, boolean trendable) {
        jdbc.sql("""
                        INSERT INTO %1$s (%2$s, trendable, reviewed_at) VALUES (:item, :trendable, now())
                        ON CONFLICT (%2$s) DO UPDATE SET trendable = EXCLUDED.trendable, reviewed_at = EXCLUDED.reviewed_at
                        """.formatted(shared.reviews(), shared.column()))
                .param("item", item).param("trendable", trendable).update();
    }

    private Trends.Sharing history(Shared shared, String item) {
        var now = OffsetDateTime.now(ZoneOffset.UTC);
        var today = now.toLocalDate();
        var days = jdbc.sql("""
                        SELECT (s.published_at AT TIME ZONE 'UTC')::date AS day,
                               count(*) AS uses, count(DISTINCT s.actor_id) AS accounts
                        %s JOIN %s t ON t.status_id = s.id
                        WHERE t.%s = :item AND %s AND s.published_at >= :first AND s.published_at <= :now %s
                        GROUP BY day
                        """.formatted(StatusSql.FROM_ACTIVE, shared.table(), shared.column(), shared.eligible(),
                        AUTHOR_ELIGIBLE))
                .param("item", item).param("now", now).param("first", firstDay(today))
                .query((rs, _) -> new TagDay(rs.getObject("day", LocalDate.class), rs.getLong("uses"),
                        rs.getLong("accounts")))
                .list();
        return new Trends.Sharing(item, TagDay.lastDays(today, HISTORY_DAYS, days));
    }

    private static OffsetDateTime firstDay(LocalDate today) {
        return today.minusDays(HISTORY_DAYS - 1).atStartOfDay().atOffset(ZoneOffset.UTC);
    }

    private List<Trends.Reviewed<Trends.Sharing>> shares(
            Shared shared, Listing listing, Optional<UUID> viewer, int limit, int offset) {
        var now = OffsetDateTime.now(ZoneOffset.UTC);
        var today = now.toLocalDate();
        var usage = new LinkedHashMap<String, List<TagDay>>();
        var reviews = new HashMap<String, @Nullable Boolean>();
        // Ranking reads only the recent window, and the week of history is read only for the page that ranking chose,
        // under the same conditions, so a busy week costs no more than a busy two days. Grouping by account first lets
        // the ranking hash its rows, where count(DISTINCT) would sort them all, and spill to disk on a busy server.
        var sql = """
                WITH sharers AS (
                    SELECT t.%1$s AS item, s.actor_id, max(s.published_at) AS latest
                    %2$s JOIN %3$s t ON t.status_id = s.id
                    WHERE %4$s AND s.published_at >= :recent AND s.published_at <= :now %5$s
                    GROUP BY t.%1$s, s.actor_id
                ), ranked AS (
                    SELECT sharers.item, count(*) AS accounts, max(sharers.latest) AS latest, review.trendable
                    FROM sharers LEFT JOIN %6$s review ON review.%1$s = sharers.item
                    WHERE %7$s
                    GROUP BY sharers.item, review.trendable HAVING count(*) >= %8$d
                    ORDER BY accounts DESC, latest DESC, sharers.item
                    LIMIT :limit OFFSET :offset
                )
                SELECT r.item, r.trendable, used.day, used.uses, used.accounts
                FROM ranked r CROSS JOIN LATERAL (
                    SELECT (s.published_at AT TIME ZONE 'UTC')::date AS day,
                           count(*) AS uses, count(DISTINCT s.actor_id) AS accounts
                    %2$s JOIN %3$s t ON t.status_id = s.id
                    WHERE t.%1$s = r.item AND %4$s AND s.published_at >= :first AND s.published_at <= :now %5$s
                    GROUP BY day
                ) used
                ORDER BY r.accounts DESC, r.latest DESC, r.item, used.day DESC
                """.formatted(shared.column(), StatusSql.FROM_ACTIVE, shared.table(), shared.eligible(),
                AUTHOR_ELIGIBLE + visible(viewer), shared.reviews(), listing.condition, MIN_SHARERS);
        page(sql, viewer, limit, offset, now).param("first", firstDay(today)).query(rs -> {
            var item = rs.getString("item");
            reviews.put(item, rs.getObject("trendable", Boolean.class));
            usage.computeIfAbsent(item, ignored -> new ArrayList<>()).add(new TagDay(
                    rs.getObject("day", LocalDate.class), rs.getLong("uses"), rs.getLong("accounts")));
        });
        return usage.entrySet().stream()
                .map(entry -> new Trends.Reviewed<>(
                        new Trends.Sharing(entry.getKey(), TagDay.lastDays(today, HISTORY_DAYS, entry.getValue())),
                        reviews.get(entry.getKey())))
                .toList();
    }

    public List<Trends.Reviewed<Status>> statuses(Listing listing, Optional<UUID> viewer, int limit, int offset) {
        var now = OffsetDateTime.now(ZoneOffset.UTC);
        // Starts from the recent likes and boosts, which are few, rather than from every post of the week, which mostly
        // have none.
        var sql = """
                WITH engagement AS (
                    SELECT l.status_id, l.actor_id FROM status_like l
                    WHERE l.activity_at BETWEEN :recent AND :now
                    UNION ALL
                    SELECT b.reblog_of_id, b.actor_id FROM status b
                    WHERE b.reblog_of_id IS NOT NULL AND b.visibility = 'public' AND NOT b.local_only
                    AND b.published_at BETWEEN :recent AND :now
                ), score AS (
                    SELECT e.status_id, count(DISTINCT a.id) AS accounts
                    FROM engagement e
                    JOIN status engaged ON engaged.id = e.status_id
                    JOIN actor a ON a.id = e.actor_id AND %s
                    WHERE a.id <> engaged.actor_id %s
                    GROUP BY e.status_id HAVING count(DISTINCT a.id) >= 2
                )
                SELECT s.id, review.trendable
                %s JOIN score ON score.status_id = s.id
                JOIN profile p ON p.actor_id = s.actor_id AND p.discoverable
                LEFT JOIN status_trend_review review ON review.status_id = s.id
                WHERE %s AND NOT s.reply AND %s
                AND s.published_at BETWEEN :first AND :now %s
                AND NOT EXISTS (
                    SELECT 1 FROM status_quote q WHERE q.status_id = s.id
                    AND NOT EXISTS (
                        SELECT 1 FROM status qs
                        JOIN actor qa ON qa.id = qs.actor_id AND %s
                        JOIN profile qp ON qp.actor_id = qa.id AND qp.discoverable
                        WHERE q.state = 'accepted' AND qs.id = q.quoted_status_id AND qs.visibility = 'public'
                        AND NOT qs.local_only AND NOT qs.sensitive AND qs.spoiler_text = '' %s
                    )
                )
                ORDER BY score.accounts DESC, s.published_at DESC, s.id DESC
                LIMIT :limit OFFSET :offset
                """.formatted(eligibleAndNotLimited("a"), LikeRepository.hiddenFrom(viewer, "a"),
                StatusSql.FROM_ACTIVE, WITHOUT_WARNING, listing.condition, AUTHOR_ELIGIBLE + visible(viewer),
                eligibleAndNotLimited("qa"), LikeRepository.hiddenFrom(viewer, "qa"));
        var reviews = new LinkedHashMap<UUID, @Nullable Boolean>();
        page(sql, viewer, limit, offset, now).param("first", now.minusDays(HISTORY_DAYS))
                .query(rs -> {
                    reviews.put(rs.getObject("id", UUID.class), rs.getObject("trendable", Boolean.class));
                });
        return statuses.findByIdsInOrder(List.copyOf(reviews.keySet())).stream()
                .map(status -> new Trends.Reviewed<>(status, reviews.get(status.id())))
                .toList();
    }

    /**
     * Limited accounts' likes and boosts don't count either, and a quote of a limited account's post doesn't trend, so that
     * nothing brings what they post to everyone.
     */
    private static String eligibleAndNotLimited(String actor) {
        return LikeRepository.eligible(actor) + " AND NOT " + ActorSql.limited(actor);
    }

    private JdbcClient.StatementSpec page(String sql, Optional<UUID> viewer, int limit, int offset, OffsetDateTime now) {
        var query = jdbc.sql(sql).param("limit", limit).param("offset", offset)
                .param("now", now).param("recent", now.minusHours(RECENT_HOURS));
        return viewer.isPresent() ? query.param("viewer", viewer.get()) : query;
    }

    private static String visible(Optional<UUID> viewer) {
        return viewer.isPresent() ? StatusSql.notHidden(":viewer") : "";
    }

    /**
     * What's shared, as a {@code status_tag} or {@code status_link} row, and where decisions about it are kept.
     *
     * @param column the shared item, in both tables
     */
    private record Shared(String table, String column, String eligible, String reviews) {
    }
}
