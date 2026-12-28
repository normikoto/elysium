package dev.biribiri.elysium.moderation.internal;

import dev.biribiri.elysium.actor.ActorSql;
import dev.biribiri.elysium.actor.DailyCounts;
import dev.biribiri.elysium.actor.DayRange;
import dev.biribiri.elysium.actor.IdPage;
import dev.biribiri.elysium.actor.ServerAccounts;
import dev.biribiri.elysium.moderation.Report;
import dev.biribiri.elysium.moderation.ReportCategory;
import dev.biribiri.elysium.moderation.ReportFilter;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Reports, with the statuses each one includes and the rules it cites.
 */
@Repository
public class ReportRepository {

    private static final String COLUMNS = """
            id, reporter_id, target_id, comment, category, forwarded, activity_uri, assigned_to, resolved_by, created_at,
            updated_at, resolved_at""";

    private static final RowMapper<Report> MAPPER = (rs, row) -> new Report(
            rs.getObject("id", UUID.class),
            rs.getObject("reporter_id", UUID.class),
            rs.getObject("target_id", UUID.class),
            rs.getString("comment"),
            ReportCategory.fromValue(rs.getString("category")).orElse(ReportCategory.OTHER),
            rs.getBoolean("forwarded"),
            rs.getString("activity_uri"),
            rs.getObject("assigned_to", UUID.class),
            rs.getObject("resolved_by", UUID.class),
            rs.getTimestamp("created_at").toInstant(),
            rs.getTimestamp("updated_at").toInstant(),
            instant(rs.getTimestamp("resolved_at")),
            List.of(),
            List.of());

    private final JdbcClient jdbc;

    ReportRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * @return whether it was saved, which it isn't if it repeats a {@code Flag} that's already been stored for this target
     */
    public boolean insert(Report report) {
        var inserted = jdbc.sql("""
                        INSERT INTO report (id, reporter_id, target_id, comment, category, forwarded, activity_uri,
                                            created_at, updated_at)
                        VALUES (:id, :reporterId, :targetId, :comment, :category, :forwarded, :activityUri,
                                :createdAt, :createdAt)
                        ON CONFLICT DO NOTHING
                        """)
                .param("id", report.id())
                .param("reporterId", report.reporterId())
                .param("targetId", report.targetId())
                .param("comment", report.comment())
                .param("category", report.category().value())
                .param("forwarded", report.forwarded())
                .param("activityUri", report.activityUri())
                .param("createdAt", report.createdAt().atOffset(ZoneOffset.UTC))
                .update() == 1;
        if (inserted && !report.statusIds().isEmpty()) {
            jdbc.sql("INSERT INTO report_status (report_id, status_id) SELECT :reportId, unnest(CAST(:ids AS uuid[]))")
                    .param("reportId", report.id())
                    .param("ids", report.statusIds().toArray(UUID[]::new))
                    .update();
        }
        if (inserted) {
            insertRules(report.id(), report.ruleIds());
        }
        return inserted;
    }

    /**
     * @param resolved whether to count by when reports were resolved, rather than when they were filed
     */
    public DailyCounts countByDay(DayRange range, boolean resolved) {
        var at = resolved ? "resolved_at" : "created_at";
        return jdbc.sql(DailyCounts.sql("count(*)",
                        "SELECT " + DayRange.dayOf(at) + " AS day FROM report WHERE " + DayRange.within(at)))
                .param("start", range.start())
                .param("end", range.end())
                .query(DailyCounts.EXTRACTOR);
    }

    public DailyCounts countAbout(ServerAccounts server, DayRange range) {
        return jdbc.sql(DailyCounts.sql("count(*)", "SELECT " + DayRange.dayOf("r.created_at")
                        + " AS day FROM report r JOIN actor a ON a.id = r.target_id WHERE " + server.matches("a")))
                .param("domain", server.domain())
                .param("start", range.start())
                .param("end", range.end())
                .query(DailyCounts.EXTRACTOR);
    }

    public Optional<Report> find(UUID id) {
        return findByIds(List.of(id)).stream().findFirst();
    }

    public List<Report> findPage(ReportFilter filter, IdPage page) {
        var sql = new StringBuilder("SELECT " + COLUMNS + " FROM report WHERE resolved_at IS ")
                .append(filter.resolved() ? "NOT NULL" : "NULL");
        var parameters = new HashMap<String, Object>();
        // Predicates are only added when needed, because PostgreSQL can't determine the type of a null parameter.
        if (filter.reporterId() != null) {
            sql.append(" AND reporter_id = :reporterId");
            parameters.put("reporterId", filter.reporterId());
        }
        if (filter.targetId() != null) {
            sql.append(" AND target_id = :targetId");
            parameters.put("targetId", filter.targetId());
        }
        sql.append(page.cursors("id", parameters)).append(page.orderAndLimit("id", parameters));
        return withStatusesAndRules(page.newestFirst(jdbc.sql(sql.toString()).params(parameters).query(MAPPER).list()));
    }

    public long countOpen() {
        return jdbc.sql("SELECT count(*) FROM report WHERE resolved_at IS NULL").query(Long.class).single();
    }

    public List<Report> findByIds(Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return withStatusesAndRules(jdbc.sql("SELECT " + COLUMNS + " FROM report WHERE id IN (:ids)")
                .param("ids", ids)
                .query(MAPPER)
                .list());
    }

    public boolean assign(UUID id, UUID adminId) {
        return jdbc.sql("UPDATE report SET assigned_to = :adminId, updated_at = now() WHERE id = :id")
                .param("id", id).param("adminId", adminId).update() == 1;
    }

    public boolean unassign(UUID id) {
        return jdbc.sql("UPDATE report SET assigned_to = NULL, updated_at = now() WHERE id = :id")
                .param("id", id).update() == 1;
    }

    /**
     * Resolving one that's resolved already keeps who did it first.
     */
    public boolean resolve(UUID id, @Nullable UUID adminId) {
        return jdbc.sql("""
                        UPDATE report SET resolved_at = coalesce(resolved_at, now()),
                                          resolved_by = CASE WHEN resolved_at IS NULL THEN :adminId ELSE resolved_by END,
                                          updated_at = now()
                        WHERE id = :id
                        """)
                .param("id", id).param("adminId", adminId).update() == 1;
    }

    public boolean reopen(UUID id) {
        return jdbc.sql("UPDATE report SET resolved_at = NULL, resolved_by = NULL, updated_at = now() WHERE id = :id")
                .param("id", id).update() == 1;
    }

    /**
     * Run it in a transaction, so that the category and its rules change together.
     *
     * @param ruleIds the rules it cites from now on
     * @return whether there was a report with this ID
     */
    public boolean update(UUID id, ReportCategory category, List<UUID> ruleIds) {
        var updated = jdbc.sql("UPDATE report SET category = :category, updated_at = now() WHERE id = :id")
                .param("id", id).param("category", category.value()).update() == 1;
        if (updated) {
            jdbc.sql("DELETE FROM report_rule WHERE report_id = :id").param("id", id).update();
            insertRules(id, ruleIds);
        }
        return updated;
    }

    /**
     * Removes the reports by and about a domain's remote actors.
     */
    public void deleteForDomain(String domain) {
        jdbc.sql("""
                        DELETE FROM report r USING actor a
                        WHERE NOT a.is_local AND %s AND (r.reporter_id = a.id OR r.target_id = a.id)
                        """.formatted(ActorSql.onDomain("a", "domain")))
                .param("domain", domain)
                .update();
    }

    public void deleteForActor(UUID actorId) {
        jdbc.sql("DELETE FROM report WHERE reporter_id = :actorId OR target_id = :actorId")
                .param("actorId", actorId)
                .update();
    }

    private void insertRules(UUID reportId, List<UUID> ruleIds) {
        if (!ruleIds.isEmpty()) {
            jdbc.sql("INSERT INTO report_rule (report_id, rule_id) SELECT :reportId, unnest(CAST(:ids AS uuid[]))")
                    .param("reportId", reportId)
                    .param("ids", ruleIds.toArray(UUID[]::new))
                    .update();
        }
    }

    private List<Report> withStatusesAndRules(List<Report> reports) {
        if (reports.isEmpty()) {
            return reports;
        }
        var ids = reports.stream().map(Report::id).toList();
        var statuses = idsByReport("""
                SELECT report_id, status_id AS id FROM report_status
                WHERE report_id IN (:ids)
                ORDER BY status_id
                """, ids);
        var rules = idsByReport("""
                SELECT rr.report_id, rr.rule_id AS id FROM report_rule rr JOIN instance_rule r ON r.id = rr.rule_id
                WHERE rr.report_id IN (:ids)
                ORDER BY r.position, r.id
                """, ids);
        return reports.stream()
                .map(report -> report.withStatusAndRuleIds(
                        statuses.getOrDefault(report.id(), List.of()), rules.getOrDefault(report.id(), List.of())))
                .toList();
    }

    /**
     * @param sql selects {@code report_id} and {@code id}, for the reports in {@code :ids}
     */
    private Map<UUID, List<UUID>> idsByReport(String sql, List<UUID> reportIds) {
        var found = new HashMap<UUID, List<UUID>>();
        jdbc.sql(sql)
                .param("ids", reportIds)
                .query((rs, row) -> Map.entry(rs.getObject("report_id", UUID.class), rs.getObject("id", UUID.class)))
                .list()
                .forEach(entry -> found.computeIfAbsent(entry.getKey(), key -> new ArrayList<>()).add(entry.getValue()));
        return found;
    }

    private static @Nullable Instant instant(@Nullable Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
