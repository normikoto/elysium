package dev.biribiri.elysium.moderation;

import dev.biribiri.elysium.actor.Actor;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.actor.DailyCounts;
import dev.biribiri.elysium.actor.DayRange;
import dev.biribiri.elysium.actor.IdPage;
import dev.biribiri.elysium.actor.Ids;
import dev.biribiri.elysium.actor.ServerAccounts;
import dev.biribiri.elysium.content.Status;
import dev.biribiri.elysium.moderation.internal.ReportRepository;
import dev.biribiri.elysium.moderation.internal.RuleRepository;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Reports to this server's admins, from local accounts and from other servers. What's reported is shared with admins on
 * purpose, so admins read reported statuses whoever they were for.
 */
@Service
public class Reports {

    public static final int MAX_COMMENT_LENGTH = 1000;
    public static final int MAX_STATUSES = 100;

    private final ReportRepository reports;
    private final RuleRepository rules;
    private final ActorService actors;
    private final ApplicationEventPublisher events;

    Reports(ReportRepository reports, RuleRepository rules, ActorService actors, ApplicationEventPublisher events) {
        this.reports = reports;
        this.rules = rules;
        this.actors = actors;
        this.events = events;
    }

    /**
     * Counts the reports filed on each day.
     */
    public DailyCounts countOpened(DayRange range) {
        return reports.countByDay(range, false);
    }

    /**
     * Counts the reports resolved on each day, leaving out those that have been reopened.
     */
    public DailyCounts countResolved(DayRange range) {
        return reports.countByDay(range, true);
    }

    /**
     * Counts the reports about a server's accounts, by when they were filed. The total isn't limited to the range.
     */
    public DailyCounts countAbout(ServerAccounts server, DayRange range) {
        return reports.countAbout(server, range);
    }

    /**
     * Files a report from a local account. Checking that the reporter can see each status is up to the caller, since it
     * depends on how the reporter found them.
     *
     * @param statuses the target's statuses that it's about
     * @param comment  plain text, or null or empty for none
     * @param category ignored when it cites rules, since a report that cites them is always a violation, as on Mastodon
     * @param ruleIds  the server's rules that it cites
     * @param forward  whether to send it on to the target's server, which only happens for a remote target
     * @throws InvalidReportException if it can't be filed as asked, such as a violation that cites no rules, or one that
     *                                cites a rule that isn't the server's, or has been deleted
     */
    @Transactional
    public Report file(UUID reporterId, Actor target, List<Status> statuses, @Nullable String comment,
                       ReportCategory category, List<UUID> ruleIds, boolean forward) {
        if (target.id().equals(reporterId)) {
            throw new InvalidReportException("You can't report yourself.");
        }
        if (!target.isActive()) {
            throw new InvalidReportException("This account can't be reported.");
        }
        if (statuses.size() > MAX_STATUSES) {
            throw new InvalidReportException("A report can't include more than %d statuses.".formatted(MAX_STATUSES));
        }
        if (statuses.stream().anyMatch(status -> !status.actorId().equals(target.id()))) {
            throw new InvalidReportException("A report can only include statuses by the account it's about.");
        }
        var cited = citedRules(ruleIds, List.of());
        var reason = cited.isEmpty() ? category : ReportCategory.VIOLATION;
        requireRulesForViolation(reason, cited);
        var report = newReport(reporterId, target.id(), ids(statuses), cleanComment(comment), reason, cited,
                forward && !actors.isLocal(target), null);
        reports.insert(report);
        events.publishEvent(new ReportFiled(report.id()));
        return report;
    }

    /**
     * Stores a report from another server, about a local account. A repeat of one that's been stored is ignored.
     * Another server's comment is cut short rather than refused, since its admins chose what to send and nobody there can
     * be asked to try again, and statuses that aren't the target's are left out.
     *
     * @param reporterId  whoever sent it, usually the other server's instance actor
     * @param statuses    the statuses that it's about
     * @param comment     plain text, or null for none
     * @param activityUri the {@code Flag}'s ID
     * @return the report, or empty if it's been stored already
     */
    @Transactional
    public Optional<Report> receive(UUID reporterId, Actor target, List<Status> statuses,
                                    @Nullable String comment, String activityUri) {
        var theirs = statuses.stream()
                .filter(status -> status.actorId().equals(target.id()))
                .limit(MAX_STATUSES)
                .toList();
        var report = newReport(reporterId, target.id(), ids(theirs),
                comment == null ? "" : Comments.truncate(comment, MAX_COMMENT_LENGTH), ReportCategory.OTHER, List.of(),
                false, activityUri);
        if (!reports.insert(report)) {
            return Optional.empty();
        }
        events.publishEvent(new ReportFiled(report.id()));
        return Optional.of(report);
    }

    public Optional<Report> find(UUID id) {
        return reports.find(id);
    }

    public List<Report> findByIds(Collection<UUID> ids) {
        return reports.findByIds(ids);
    }

    /**
     * Newest first.
     */
    public List<Report> list(ReportFilter filter, IdPage page) {
        return reports.findPage(filter, page);
    }

    public long countOpen() {
        return reports.countOpen();
    }

    /**
     * @return the report, or empty if there's none with this ID
     */
    public Optional<Report> assign(UUID id, UUID adminId) {
        return reports.assign(id, adminId) ? reports.find(id) : Optional.empty();
    }

    public Optional<Report> unassign(UUID id) {
        return reports.unassign(id) ? reports.find(id) : Optional.empty();
    }

    public Optional<Report> resolve(UUID id, @Nullable UUID adminId) {
        return reports.resolve(id, adminId) ? reports.find(id) : Optional.empty();
    }

    public Optional<Report> reopen(UUID id) {
        return reports.reopen(id) ? reports.find(id) : Optional.empty();
    }

    /**
     * Changes why it was reported. Any other category than a violation drops the rules it cites. Rules given without a
     * category make it a violation, and a violation keeps the rules it cites unless others are given.
     *
     * @param category null to keep it, unless rules are given
     * @param ruleIds  null to keep them. Any it cites already can be given again even if they've been deleted since.
     * @return the report, or empty if there's none with this ID
     * @throws InvalidReportException if it would be a violation that cites no rules, or cite a rule that isn't the
     *                                server's
     */
    @Transactional
    public Optional<Report> update(UUID id, @Nullable ReportCategory category, @Nullable List<UUID> ruleIds) {
        var found = reports.find(id);
        if (found.isEmpty() || (category == null && ruleIds == null)) {
            return found;
        }
        var report = found.get();
        ReportCategory reason;
        if (category != null) {
            reason = category;
        } else if (ruleIds != null && !ruleIds.isEmpty()) {
            reason = ReportCategory.VIOLATION;
        } else {
            reason = report.category();
        }
        List<UUID> cited;
        if (reason != ReportCategory.VIOLATION) {
            cited = List.of();
        } else if (ruleIds == null) {
            cited = report.ruleIds();
        } else {
            cited = citedRules(ruleIds, report.ruleIds());
        }
        requireRulesForViolation(reason, cited);
        return reports.update(id, reason, cited) ? reports.find(id) : Optional.empty();
    }

    /**
     * Removes the reports by and about a blocked server's actors.
     */
    public void removeForDomain(String domain) {
        reports.deleteForDomain(domain);
    }

    /**
     * Removes the reports by and about a deleted account.
     */
    public void removeForActor(UUID actorId) {
        reports.deleteForActor(actorId);
    }

    private static List<UUID> ids(List<Status> statuses) {
        return statuses.stream().map(Status::id).distinct().toList();
    }

    /**
     * @param alreadyCited rules that may be cited even if they've been deleted, since the report cites them already
     * @return the rules, without repeats, in their order, as they're read back
     */
    private List<UUID> citedRules(List<UUID> ruleIds, List<UUID> alreadyCited) {
        var wanted = new HashSet<>(ruleIds);
        var cited = new HashSet<>(alreadyCited);
        var usable = rules.findByIds(wanted, true).stream()
                .filter(rule -> !rule.isDeleted() || cited.contains(rule.id()))
                .map(Rule::id)
                .toList();
        if (usable.size() != wanted.size()) {
            throw new InvalidReportException("A report can only cite the server's rules.");
        }
        return usable;
    }

    private static void requireRulesForViolation(ReportCategory category, List<UUID> ruleIds) {
        if (category == ReportCategory.VIOLATION && ruleIds.isEmpty()) {
            throw new InvalidReportException("A report about breaking the server's rules has to say which.");
        }
    }

    private static Report newReport(UUID reporterId, UUID targetId, List<UUID> statusIds, String comment,
                                    ReportCategory category, List<UUID> ruleIds, boolean forwarded,
                                    @Nullable String activityUri) {
        var now = Instant.now();
        return new Report(Ids.timeOrdered(now), reporterId, targetId, comment, category, forwarded, activityUri, null,
                null, now, now, null, statusIds, ruleIds);
    }

    private static String cleanComment(@Nullable String comment) {
        if (comment == null) {
            return "";
        }
        if (comment.length() > MAX_COMMENT_LENGTH) {
            throw new InvalidReportException(
                    "Comments can't be longer than %d characters.".formatted(MAX_COMMENT_LENGTH));
        }
        if (!Comments.isStorable(comment)) {
            throw new InvalidReportException("Comments can't contain invalid characters.");
        }
        return comment.strip();
    }
}
