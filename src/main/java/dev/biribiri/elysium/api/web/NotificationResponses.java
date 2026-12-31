package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.actor.Actor;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.actor.InstanceProperties;
import dev.biribiri.elysium.content.CustomEmoji;
import dev.biribiri.elysium.content.CustomEmojis;
import dev.biribiri.elysium.content.PostFilter;
import dev.biribiri.elysium.content.ReactionService;
import dev.biribiri.elysium.content.StatusReaction;
import dev.biribiri.elysium.content.StatusService;
import dev.biribiri.elysium.graph.FollowSeverance;
import dev.biribiri.elysium.graph.FollowSeverances;
import dev.biribiri.elysium.moderation.AccountWarning;
import dev.biribiri.elysium.moderation.DomainBlocks;
import dev.biribiri.elysium.moderation.Reports;
import dev.biribiri.elysium.moderation.Warnings;
import dev.biribiri.elysium.notification.Conversation;
import dev.biribiri.elysium.notification.Notification;
import dev.biribiri.elysium.notification.NotificationGroup;
import dev.biribiri.elysium.notification.NotificationRequest;
import dev.biribiri.elysium.notification.NotificationService;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Builds notification, notification group, notification request, and conversation responses, loading what they embed
 * together rather than one query each. Notifications whose account, status, report,
 * severed follows, or warning can't be shown are left out.
 */
@Component
class NotificationResponses {

    private static final Optional<PostFilter.Context> NOTIFICATIONS = Optional.of(PostFilter.Context.NOTIFICATIONS);

    private final ActorService actors;
    private final AccountResponses accounts;
    private final StatusService statuses;
    private final StatusResponses statusResponses;
    private final DomainBlocks blocks;
    private final Reports reports;
    private final ReactionService reactions;
    private final CustomEmojis emojis;
    private final InstanceProperties instance;
    private final NotificationService notifications;
    private final FollowSeverances severances;
    private final Warnings warnings;

    NotificationResponses(ActorService actors, AccountResponses accounts, StatusService statuses,
                          StatusResponses statusResponses, DomainBlocks blocks, Reports reports, ReactionService reactions,
                          CustomEmojis emojis, InstanceProperties instance, NotificationService notifications,
                          FollowSeverances severances, Warnings warnings) {
        this.warnings = warnings;
        this.severances = severances;
        this.notifications = notifications;
        this.reactions = reactions;
        this.emojis = emojis;
        this.instance = instance;
        this.reports = reports;
        this.actors = actors;
        this.accounts = accounts;
        this.statuses = statuses;
        this.statusResponses = statusResponses;
        this.blocks = blocks;
    }

    List<NotificationResponse> notifications(UUID viewer, List<Notification> found) {
        var accountMap = accounts(Stream.concat(
                found.stream().map(Notification::accountId),
                found.stream().map(Notification::targetId).filter(Objects::nonNull)).distinct().toList());
        var statusMap = statuses(viewer, found.stream().map(Notification::statusId).filter(Objects::nonNull).toList(),
                NOTIFICATIONS);
        var reportMap = reports(found.stream().map(Notification::reportId).filter(Objects::nonNull).toList());
        var reactionMap = reactions.findAll(found.stream().map(Notification::reactionId).filter(Objects::nonNull).toList());
        var emojiMap = emojis.findAll(reactionMap.values().stream().map(StatusReaction::emojiId).filter(Objects::nonNull)
                .distinct().toList()).stream().collect(Collectors.toMap(CustomEmoji::id, Function.identity()));
        var severanceMap = severances(found.stream().map(Notification::severanceId).filter(Objects::nonNull).toList());
        var warningMap = warnings(found.stream().map(Notification::warningId).filter(Objects::nonNull).toList());
        var seen = notifications.seen(viewer);
        return found.stream().filter(n -> accountMap.containsKey(n.accountId()))
                .filter(n -> n.statusId() == null || statusMap.containsKey(n.statusId()))
                .filter(n -> n.reportId() == null || reportMap.containsKey(n.reportId()))
                .filter(n -> n.reactionId() == null || reactionMap.containsKey(n.reactionId()))
                .filter(n -> n.targetId() == null || accountMap.containsKey(n.targetId()))
                .filter(n -> n.severanceId() == null || severanceMap.containsKey(n.severanceId()))
                .filter(n -> n.warningId() == null || warningMap.containsKey(n.warningId()))
                .map(n -> {
                    var reaction = n.reactionId() == null ? null : reactionMap.get(n.reactionId());
                    var emoji = reaction == null || reaction.emojiId() == null ? null : emojiMap.get(reaction.emojiId());
                    return new NotificationResponse(Long.toString(n.id()), n.type(), ApiTimestamps.format(n.createdAt()),
                            Objects.requireNonNull(accountMap.get(n.accountId())), statusMap.get(n.statusId()),
                            n.groupKey() == null ? "ungrouped-" + n.id() : n.groupKey(),
                            n.reportId() == null ? null : reportMap.get(n.reportId()),
                            reaction == null ? null : ReactionService.nameOf(reaction.name(), emoji),
                            emoji == null ? null : emoji.url(instance).toString(),
                            n.targetId() == null ? null : accountMap.get(n.targetId()),
                            n.severanceId() == null ? null : severanceMap.get(n.severanceId()),
                            n.warningId() == null ? null : warningMap.get(n.warningId()),
                            new NotificationResponse.Pleroma(seen.test(n)));
                }).toList();
    }

    /**
     * Leaves out a request whose sender can't be shown, as {@link #notifications} does.
     */
    List<NotificationRequestResponse> requests(UUID viewer, List<NotificationRequest> found) {
        var accountMap = accounts(found.stream().map(NotificationRequest::senderId).distinct().toList());
        var statusMap = statuses(viewer, found.stream().map(NotificationRequest::lastStatusId).filter(Objects::nonNull)
                .distinct().toList(), NOTIFICATIONS);
        return found.stream().filter(r -> accountMap.containsKey(r.senderId()))
                .map(r -> new NotificationRequestResponse(r.id().toString(), ApiTimestamps.format(r.createdAt()),
                        ApiTimestamps.format(r.updatedAt()), Objects.requireNonNull(accountMap.get(r.senderId())),
                        Long.toString(r.notificationsCount()),
                        r.lastStatusId() == null ? null : statusMap.get(r.lastStatusId())))
                .toList();
    }

    GroupedNotificationsResponse groups(UUID viewer, List<NotificationGroup> found, boolean partial) {
        var accountMap = accounts(found.stream().flatMap(g -> g.sampleAccountIds().stream()).distinct().toList());
        var statusMap = statuses(viewer,
                found.stream().map(NotificationGroup::statusId).filter(Objects::nonNull).distinct().toList(), NOTIFICATIONS);
        var reportMap = reports(found.stream().map(NotificationGroup::reportId).filter(Objects::nonNull).distinct().toList());
        var severanceMap = severances(found.stream().map(NotificationGroup::severanceId).filter(Objects::nonNull).toList());
        var warningMap = warnings(found.stream().map(NotificationGroup::warningId).filter(Objects::nonNull).toList());
        var visible = found.stream().filter(g -> g.statusId() == null || statusMap.containsKey(g.statusId()))
                .filter(g -> g.reportId() == null || reportMap.containsKey(g.reportId()))
                .filter(g -> g.severanceId() == null || severanceMap.containsKey(g.severanceId()))
                .filter(g -> g.warningId() == null || warningMap.containsKey(g.warningId()))
                .filter(g -> g.sampleAccountIds().stream().anyMatch(accountMap::containsKey)).toList();
        var fullIds = new LinkedHashSet<UUID>();
        var allIds = new LinkedHashSet<UUID>();
        for (var group : visible) {
            var ids = group.sampleAccountIds().stream().filter(accountMap::containsKey).toList();
            allIds.addAll(ids);
            fullIds.addAll(partial ? ids.subList(0, 1) : ids);
        }
        return new GroupedNotificationsResponse(fullIds.stream().map(accountMap::get).toList(),
                partial ? allIds.stream().filter(id -> !fullIds.contains(id)).map(accountMap::get)
                        .map(GroupedNotificationsResponse.PartialAccount::from).toList() : null,
                visible.stream().map(NotificationGroup::statusId).filter(Objects::nonNull).distinct().map(statusMap::get).toList(),
                visible.stream().map(g -> NotificationGroupResponse.from(g, g.sampleAccountIds().stream()
                        .filter(accountMap::containsKey).map(UUID::toString).toList(),
                        g.reportId() == null ? null : reportMap.get(g.reportId()),
                        g.severanceId() == null ? null : severanceMap.get(g.severanceId()),
                        g.warningId() == null ? null : warningMap.get(g.warningId()))).toList());
    }

    List<ConversationResponse> conversations(UUID viewer, List<Conversation> found) {
        var ids = new HashSet<UUID>();
        found.forEach(c -> ids.addAll(c.accountIds()));
        ids.add(viewer);
        var accountMap = accounts(ids);
        var statusMap = statuses(viewer, found.stream().map(Conversation::lastStatusId).toList(), Optional.empty());
        return found.stream().filter(c -> statusMap.containsKey(c.lastStatusId())).map(c -> {
            var people = c.accountIds().stream().map(accountMap::get).filter(Objects::nonNull).toList();
            if (people.isEmpty() && accountMap.containsKey(viewer)) people = List.of(accountMap.get(viewer));
            return new ConversationResponse(
                    c.id().toString(), c.unread(), people, Objects.requireNonNull(statusMap.get(c.lastStatusId())));
        }).toList();
    }

    List<AccountResponse> accountList(List<UUID> ids) {
        var found = accounts(ids);
        return ids.stream().map(found::get).filter(Objects::nonNull).toList();
    }

    private Map<UUID, AccountResponse> accounts(Collection<UUID> ids) {
        var found = actors.findByIds(ids).stream().filter(Actor::isActive).toList();
        var blocked = blocks.blockedAmong(found.stream().filter(a -> !actors.isLocal(a)).toList());
        return accounts.byId(found.stream().filter(a -> !blocked.contains(a.id())).toList());
    }

    private Map<UUID, SeveranceEventResponse> severances(Collection<UUID> ids) {
        return severances.findAll(ids).values().stream()
                .collect(Collectors.toMap(FollowSeverance::id, SeveranceEventResponse::from));
    }

    private Map<UUID, AccountWarningResponse> warnings(Collection<UUID> ids) {
        if (ids.isEmpty()) return Map.of();
        var found = warnings.findAll(ids).values();
        var targets = accounts(found.stream().map(AccountWarning::targetId).distinct().toList());
        return found.stream().filter(warning -> targets.containsKey(warning.targetId()))
                .collect(Collectors.toMap(AccountWarning::id, warning -> AccountWarningResponse.from(
                        warning, Objects.requireNonNull(targets.get(warning.targetId())))));
    }

    /**
     * The account a report is about is shown even when it's suspended since, which is often what came of it.
     */
    private Map<UUID, ReportResponse> reports(Collection<UUID> ids) {
        if (ids.isEmpty()) return Map.of();
        var found = reports.findByIds(ids);
        var targets = accounts.byId(actors.findByIds(found.stream().map(r -> r.targetId()).distinct().toList()));
        return found.stream().filter(report -> targets.containsKey(report.targetId()))
                .collect(Collectors.toMap(
                        r -> r.id(), r -> ReportResponse.from(r, Objects.requireNonNull(targets.get(r.targetId())))));
    }

    /**
     * A notification about a status that the viewer's filters hide is left out with it.
     */
    private Map<UUID, StatusResponse> statuses(UUID viewer, Collection<UUID> ids, Optional<PostFilter.Context> context) {
        var found = statuses.findVisible(ids, viewer);
        return statusResponses.list(found, Optional.of(viewer), context).stream()
                .collect(Collectors.toMap(s -> UUID.fromString(s.id()), Function.identity()));
    }
}
