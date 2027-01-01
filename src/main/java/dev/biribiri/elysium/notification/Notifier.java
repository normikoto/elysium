package dev.biribiri.elysium.notification;

import dev.biribiri.elysium.auth.AccountActions;
import dev.biribiri.elysium.auth.Permission;
import dev.biribiri.elysium.content.BoostService;
import dev.biribiri.elysium.content.StatusBoost;
import dev.biribiri.elysium.content.PollEnded;
import dev.biribiri.elysium.content.PollService;
import dev.biribiri.elysium.content.QuoteAccepted;
import dev.biribiri.elysium.content.QuoteRemoved;
import dev.biribiri.elysium.content.QuoteReviewRequested;
import dev.biribiri.elysium.content.QuoteReviewed;
import dev.biribiri.elysium.content.QuoteService;
import dev.biribiri.elysium.content.QuoteState;
import dev.biribiri.elysium.content.RemoteStatusEdited;
import dev.biribiri.elysium.content.StatusEdited;
import dev.biribiri.elysium.content.StatusLiked;
import dev.biribiri.elysium.content.StatusQuote;
import dev.biribiri.elysium.content.StatusReacted;
import dev.biribiri.elysium.content.StatusReblogged;
import dev.biribiri.elysium.content.StatusStored;
import dev.biribiri.elysium.content.StatusThreadsMerged;
import dev.biribiri.elysium.content.ThreadMuteService;
import dev.biribiri.elysium.graph.AccountBlocked;
import dev.biribiri.elysium.graph.FollowEstablished;
import dev.biribiri.elysium.graph.FollowMoved;
import dev.biribiri.elysium.graph.FollowRequestAuthorized;
import dev.biribiri.elysium.graph.FollowRequestReceived;
import dev.biribiri.elysium.graph.FollowService;
import dev.biribiri.elysium.graph.FollowSeverances;
import dev.biribiri.elysium.graph.FollowsSevered;
import dev.biribiri.elysium.moderation.ReportFiled;
import dev.biribiri.elysium.moderation.Reports;
import dev.biribiri.elysium.moderation.WarningIssued;
import dev.biribiri.elysium.moderation.Warnings;
import dev.biribiri.elysium.notification.internal.ConversationRepository;
import dev.biribiri.elysium.notification.internal.NotificationRepository;
import dev.biribiri.elysium.notification.internal.NotificationScreening;
import dev.biribiri.elysium.timeline.TimelineService;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * Makes notifications, and adds direct statuses to conversations, from what other modules publish. A recipient that
 * filters or hides the sender gets a filtered notification or none at all, as {@link NotificationScreening} decides.
 */
@Service
public class Notifier {
    private final ConversationRepository conversations;
    private final NotificationRepository notifications;
    private final QuoteService quotes;
    private final BoostService boosts;
    private final Reports reports;
    private final AccountActions accounts;
    private final PollService polls;
    private final ThreadMuteService threadMutes;
    private final FollowService follows;
    private final FollowSeverances severances;
    private final TimelineService timelines;
    private final Warnings warnings;
    private final NotificationScreening screening;
    private final ApplicationEventPublisher events;

    Notifier(ConversationRepository conversations, NotificationRepository notifications, QuoteService quotes,
             BoostService boosts, Reports reports, AccountActions accounts, PollService polls,
             ThreadMuteService threadMutes, FollowService follows, FollowSeverances severances, TimelineService timelines,
             Warnings warnings, NotificationScreening screening, ApplicationEventPublisher events) {
        this.screening = screening;
        this.warnings = warnings;
        this.follows = follows;
        this.severances = severances;
        this.timelines = timelines;
        this.threadMutes = threadMutes;
        this.boosts = boosts;
        this.polls = polls;
        this.events = events;
        this.conversations = conversations;
        this.notifications = notifications;
        this.quotes = quotes;
        this.reports = reports;
        this.accounts = accounts;
    }

    /**
     * Tells those who can handle reports now, as on Mastodon, except one who filed it. Someone given a role later isn't
     * told about reports from before, but finds them on the admin page.
     */
    @ApplicationModuleListener
    public void on(ReportFiled event) {
        var report = reports.find(event.reportId());
        if (report.isEmpty()) return;
        notifications.lock();
        for (var admin : accounts.activeWith(Permission.MANAGE_REPORTS)) {
            if (!admin.equals(report.get().reporterId())) {
                notified(admin, notifications.insertReport(admin, report.get().reporterId(), report.get().id()));
            }
        }
    }

    /**
     * A backfilled status is old, and never direct, so it neither notifies nor joins a conversation.
     */
    @ApplicationModuleListener
    public void on(StatusStored event) {
        if (event.backfilled()) return;
        project(event.statusId(), recipient -> true);
        subscribed(event.statusId());
    }

    /**
     * Mastodon's {@code status}: tells the local accounts that asked to be notified of the author's statuses. As on
     * Mastodon, only a status that reaches the follower's home timeline does, and never a reply to anyone but its author,
     * even one the home timeline shows, such as a reply to the follower, who is told of it as a mention.
     */
    private void subscribed(UUID statusId) {
        var preview = conversations.source(statusId);
        if (preview.isEmpty() || conversations.repliesToOthers(statusId)) return;
        var authorId = preview.get().authorId();
        if (follows.notifiedFollowerIds(authorId).isEmpty()) return;
        notifications.lock();
        // Read again under the lock, as project does, since a domain block's cleanup can have finished since. Only what
        // following the author puts in the home timeline notifies, as on Mastodon, and not what a followed tag adds.
        var recipients = timelines.homeViewersByFollows(statusId, follows.notifiedFollowerIds(authorId));
        if (recipients.isEmpty()) return;
        conversations.holdActors(people(recipients, authorId));
        conversations.holdSource(statusId).ifPresent(source -> {
            for (var recipient : recipients) {
                if (!threadMuted(recipient, source.id())) {
                    notified(recipient, notifications.insert(recipient, source.authorId(), "status", source.id(), source.id(), null));
                }
            }
        });
    }

    /**
     * Only the accounts an edit mentions for the first time hear about it, as on Mastodon, so that one who's already been
     * told isn't told again.
     */
    @ApplicationModuleListener
    public void on(StatusEdited event) {
        quotedUpdate(event.statusId(), event.authorId(), event.editedAt());
        boostedUpdate(event.statusId(), event.authorId(), event.editedAt());
        if (event.addedMentions().isEmpty()) return;
        project(event.statusId(), Set.copyOf(event.addedMentions())::contains);
    }

    @ApplicationModuleListener
    public void on(RemoteStatusEdited event) {
        quotedUpdate(event.statusId(), event.authorId(), event.editedAt());
        boostedUpdate(event.statusId(), event.authorId(), event.editedAt());
    }

    /**
     * Tells the local authors of accepted quotes of a status that it's been edited, as Mastodon does, since what they
     * quoted has changed. Each edit is told once, however often this runs.
     */
    private void quotedUpdate(UUID statusId, UUID editorId, Instant editedAt) {
        var quoting = new HashMap<>(quotes.findLocalQuotes(statusId));
        quoting.values().removeIf(editorId::equals);
        if (quoting.isEmpty()) return;
        notifications.lock();
        conversations.holdActors(people(List.copyOf(quoting.values()), editorId));
        quoting.forEach((quoteId, authorId) -> {
            conversations.holdSource(quoteId).filter(source -> source.authorId().equals(authorId))
                    .filter(source -> !threadMuted(authorId, source.id()))
                    .ifPresent(source -> notified(authorId, notifications.insertQuotedUpdate(authorId, editorId,
                            UUID.nameUUIDFromBytes((quoteId + "\n" + editedAt.toEpochMilli())
                                    .getBytes(StandardCharsets.UTF_8)), quoteId)));
        });
    }

    /**
     * Mastodon's {@code update}: tells the local accounts that boosted a status that it's been edited, since what they
     * shared with their followers has changed. Each edit is told once, however often this runs.
     */
    private void boostedUpdate(UUID statusId, UUID editorId, Instant editedAt) {
        var boosting = boosts.findLocal(statusId).stream()
                .filter(boost -> !boost.actorId().equals(editorId)).toList();
        if (boosting.isEmpty()) return;
        notifications.lock();
        conversations.holdActors(people(boosting.stream().map(StatusBoost::actorId).toList(), editorId));
        conversations.holdSource(statusId).filter(source -> source.authorId().equals(editorId)).ifPresent(source -> {
            for (var boost : boosting) {
                if (conversations.currentReblog(boost.id(), boost.actorId(), statusId)
                        && !threadMuted(boost.actorId(), source.id())) {
                    notified(boost.actorId(), notifications.insertUpdate(boost.actorId(), editorId,
                            UUID.nameUUIDFromBytes((boost.id() + "\n" + editedAt.toEpochMilli())
                                    .getBytes(StandardCharsets.UTF_8)), source.id(), boost.id()));
                }
            }
        });
    }

    /**
     * Tells a local author that their status was quoted, once the quote is approved, or needed no approval. A quote that
     * waited for them to review it has its notification replaced, as an approved follow request's is.
     */
    @ApplicationModuleListener
    public void on(QuoteAccepted event) {
        if (event.authorId().equals(event.quotedAuthorId())
                || conversations.localRecipients(List.of(event.quotedAuthorId())).isEmpty()) return;
        notifications.lock();
        conversations.holdActors(List.of(event.authorId(), event.quotedAuthorId()));
        notifications.deletePendingQuote(event.quotedAuthorId(), event.statusId());
        conversations.holdSource(event.statusId()).filter(source -> source.authorId().equals(event.authorId()))
                .filter(source -> !threadMuted(event.quotedAuthorId(), source.id()))
                .ifPresent(source -> notified(event.quotedAuthorId(), notifications.insertQuote(event.quotedAuthorId(), event.authorId(), source.id())));
    }

    /**
     * Asks a local author to review a quote of their status. One that's been decided by the time this runs isn't asked
     * about, and asking again replaces the old notification, so that it's new again.
     */
    @ApplicationModuleListener
    public void on(QuoteReviewRequested event) {
        if (conversations.localRecipients(List.of(event.quotedAuthorId())).isEmpty()) return;
        notifications.lock();
        conversations.holdActors(List.of(event.authorId(), event.quotedAuthorId()));
        var waiting = quotes.find(event.statusId())
                .filter(quote -> quote.isUnderReview() && event.quotedAuthorId().equals(quote.quotedAccountId()));
        if (waiting.isEmpty()) return;
        conversations.holdSource(event.statusId()).filter(source -> source.authorId().equals(event.authorId()))
                .ifPresent(source -> {
                    notifications.deletePendingQuote(event.quotedAuthorId(), source.id());
                    notified(event.quotedAuthorId(),
                            notifications.insertPendingQuote(event.quotedAuthorId(), event.authorId(), source.id()));
                });
    }

    /**
     * A rejected quote takes its request's notification with it. An approved one is replaced on {@link QuoteAccepted}.
     */
    @ApplicationModuleListener
    public void on(QuoteReviewed event) {
        if (!event.accepted()) {
            notifications.deletePendingQuote(event.quotedAuthorId(), event.statusId());
        }
    }

    /**
     * Takes back what the quoted author was told of a quote that an edit removed. The edit can have made the status quote
     * another of their statuses, whose notification can be stored before this runs, so only what the quote is now doesn't
     * show is removed.
     */
    @ApplicationModuleListener
    public void on(QuoteRemoved event) {
        notifications.lock();
        var current = quotes.find(event.statusId()).filter(quote -> event.quotedAuthorId().equals(quote.quotedAccountId()));
        if (current.filter(quote -> quote.state() == QuoteState.ACCEPTED).isEmpty()) {
            notifications.deleteQuote(event.quotedAuthorId(), event.statusId());
        }
        if (current.filter(StatusQuote::isUnderReview).isEmpty()) {
            notifications.deletePendingQuote(event.quotedAuthorId(), event.statusId());
        }
    }

    /**
     * Tells the local voters in a poll that it's ended, and its author if they're local, as on Mastodon. The author is
     * who it's from, so a voter who mutes them isn't told.
     */
    @ApplicationModuleListener
    public void on(PollEnded event) {
        var told = new ArrayList<>(conversations.localRecipients(polls.findVoters(event.statusId())));
        if (event.local() && !told.contains(event.authorId())) {
            told.add(event.authorId());
        }
        if (told.isEmpty()) return;
        notifications.lock();
        conversations.holdActors(people(told, event.authorId()));
        conversations.holdSource(event.statusId()).filter(source -> source.authorId().equals(event.authorId()))
                .ifPresent(source -> told.stream().filter(recipient -> !threadMuted(recipient, source.id())).forEach(
                        recipient -> notified(recipient, notifications.insertPoll(recipient, event.authorId(), source.id()))));
    }

    /**
     * @param told which of the local accounts it concerns to notify, and add it to a conversation for
     */
    private void project(UUID statusId, Predicate<UUID> told) {
        // Most stored statuses involve nobody here, so they're turned away before the lock every notification write queues on.
        if (!concernsAnyoneHere(statusId)) return;
        notifications.lock();
        // Read again under the lock, since a domain block's cleanup can have finished since.
        var preview = conversations.source(statusId);
        if (preview.isEmpty()) return;
        var mentioned = conversations.mentions(statusId);
        var people = people(mentioned, preview.get().authorId());
        conversations.holdActors(people);
        conversations.holdSource(statusId).ifPresent(source -> {
            for (var recipient : conversations.localRecipients(mentioned)) {
                if (!recipient.equals(source.authorId()) && told.test(recipient) && !threadMuted(recipient, source.id())) {
                    notified(recipient, notifications.insert(recipient, source.authorId(), "mention", source.id(), source.id(), null));
                }
            }
            if (source.direct()) {
                for (var recipient : conversations.localRecipients(people)) {
                    if (told.test(recipient) && (recipient.equals(source.authorId()) || joins(recipient, source))) {
                        conversations.add(source, recipient, people).ifPresent(conversation ->
                                events.publishEvent(new ConversationUpdated(conversation, recipient)));
                    }
                }
            }
        });
    }

    /**
     * A direct status that the recipient's policy filters joins its conversation only once the recipient accepts the
     * sender's request, unlike on Mastodon, so that an unsolicited message stays out of sight until then. A muted thread
     * adds no mention, and so no request to accept, so a filtered status in one joins as it did before policies.
     */
    private boolean joins(UUID recipient, ConversationRepository.Source source) {
        if (notifications.isHidden(recipient, source.authorId())) return false;
        return switch (screening.decide(recipient, source.authorId(), "mention", source.id())) {
            case ACCEPT -> true;
            case FILTER -> threadMuted(recipient, source.id());
            case DROP -> false;
        };
    }

    private boolean concernsAnyoneHere(UUID statusId) {
        var source = conversations.source(statusId);
        if (source.isEmpty()) return false;
        var mentioned = conversations.mentions(statusId);
        var here = conversations.localRecipients(people(mentioned, source.get().authorId()));
        return source.get().direct() ? !here.isEmpty()
                : here.stream().anyMatch(id -> mentioned.contains(id) && !id.equals(source.get().authorId()));
    }

    /**
     * As on Mastodon, a muted thread's notifications are never added, so unmuting it doesn't bring back what came while
     * it was muted. A direct status still joins its conversation, and a quote waiting for review still asks for it, since
     * the account has to decide on it.
     */
    private boolean threadMuted(UUID recipient, UUID statusId) {
        return threadMutes.isMuted(recipient, statusId);
    }

    private void notified(UUID recipient, Optional<Long> notification) {
        notification.ifPresent(id -> events.publishEvent(new NotificationAdded(id, recipient)));
    }

    private static List<UUID> people(List<UUID> mentioned, UUID author) {
        var people = new ArrayList<>(mentioned);
        people.add(author);
        return people;
    }

    /**
     * Requests are normally approved through {@link FollowRequestAuthorized}, including when the account stops approving
     * followers by hand. A remote request that's repeated after that, before its approval runs, is accepted as a new
     * follow instead, so its request's notification is replaced here.
     */
    @ApplicationModuleListener
    public void on(FollowEstablished event) {
        followed(event.followId(), event.followerId(), event.followedId());
    }

    private void followed(UUID followId, UUID followerId, UUID followedId) {
        notifications.lock();
        conversations.holdActors(List.of(followerId, followedId));
        notifications.deleteFollowRequest(followId);
        if (conversations.currentFollow(followId, followerId, followedId)) {
            notified(followedId, notifications.insert(followedId, followerId, "follow", followId, null, followId));
        }
    }

    /**
     * Mastodon's {@code move}, from the account that moved, which is shown with the account it moved to.
     */
    @ApplicationModuleListener
    public void on(FollowMoved event) {
        notifications.lock();
        conversations.holdActors(List.of(event.followerId(), event.fromId(), event.toId()));
        notified(event.followerId(), notifications.insertMove(event.followerId(), event.fromId(), event.moveId(), event.toId()));
    }

    /**
     * Mastodon's {@code severed_relationships}. A suspended account gets it too, to find if its suspension ends.
     */
    @ApplicationModuleListener
    public void on(FollowsSevered event) {
        notifications.lock();
        conversations.holdActors(List.of(event.accountId()));
        if (severances.find(event.severanceId()).isPresent()) {
            notified(event.accountId(), notifications.insertSeverance(event.accountId(), event.severanceId()));
        }
    }

    /**
     * Mastodon's {@code moderation_warning}. A suspended account gets it too, to find if its suspension ends.
     */
    @ApplicationModuleListener
    public void on(WarningIssued event) {
        notifications.lock();
        conversations.holdActors(List.of(event.targetId()));
        if (warnings.find(event.warningId()).isPresent()) {
            notified(event.targetId(), notifications.insertWarning(event.targetId(), event.warningId()));
        }
    }

    @ApplicationModuleListener
    public void on(FollowRequestReceived event) {
        notifications.lock();
        conversations.holdActors(List.of(event.followerId(), event.followedId()));
        if (conversations.currentFollowRequest(event.followId(), event.followerId(), event.followedId())) {
            notified(event.followedId(), notifications.insert(
                    event.followedId(), event.followerId(), "follow_request", event.followId(), null, event.followId()));
        }
    }

    /**
     * The request's notification becomes a follow, unlike on Mastodon, so the new follower stays in the account's
     * notifications. It's only added while the follow stands, so a repeat after an unfollow doesn't bring it back. A
     * rejected or withdrawn request takes its notification with it.
     */
    @ApplicationModuleListener
    public void on(FollowRequestAuthorized event) {
        followed(event.followId(), event.followerId(), event.followedId());
    }

    @ApplicationModuleListener
    public void on(StatusLiked event) {
        if (event.actorId().equals(event.authorId())
                || conversations.localRecipients(List.of(event.authorId())).isEmpty()) return;
        notifications.lock();
        conversations.holdActors(List.of(event.actorId(), event.authorId()));
        conversations.holdSource(event.statusId()).filter(source -> source.authorId().equals(event.authorId()))
                .filter(source -> !conversations.localRecipients(List.of(event.authorId())).isEmpty())
                .filter(source -> conversations.currentLike(event.likeId(), event.actorId(), event.statusId()))
                .filter(source -> !threadMuted(event.authorId(), source.id()))
                .ifPresent(source -> notified(event.authorId(), notifications.insertFavourite(event.authorId(), event.actorId(), event.likeId(), source.id())));
    }

    @ApplicationModuleListener
    public void on(StatusReacted event) {
        if (event.actorId().equals(event.authorId())
                || conversations.localRecipients(List.of(event.authorId())).isEmpty()) return;
        notifications.lock();
        conversations.holdActors(List.of(event.actorId(), event.authorId()));
        conversations.holdSource(event.statusId()).filter(source -> source.authorId().equals(event.authorId()))
                .filter(source -> !conversations.localRecipients(List.of(event.authorId())).isEmpty())
                .filter(source -> conversations.currentReaction(event.reactionId(), event.actorId(), event.statusId()))
                .filter(source -> !threadMuted(event.authorId(), source.id()))
                .ifPresent(source -> notified(event.authorId(),
                        notifications.insertReaction(event.authorId(), event.actorId(), event.reactionId(), source.id())));
    }

    @ApplicationModuleListener
    public void on(StatusReblogged event) {
        if (event.actorId().equals(event.authorId())
                || conversations.localRecipients(List.of(event.authorId())).isEmpty()) return;
        notifications.lock();
        conversations.holdActors(List.of(event.actorId(), event.authorId()));
        conversations.holdSource(event.statusId()).filter(source -> source.authorId().equals(event.authorId()))
                .filter(source -> !conversations.localRecipients(List.of(event.authorId())).isEmpty())
                .filter(source -> conversations.currentReblog(event.boostId(), event.actorId(), event.statusId()))
                .filter(source -> !threadMuted(event.authorId(), source.id()))
                .ifPresent(source -> notified(event.authorId(), notifications.insertReblog(event.authorId(), event.actorId(), event.boostId(), source.id())));
    }

    /**
     * What's already been said between the two goes, as on Mastodon, while new notifications are kept out by the block.
     */
    @ApplicationModuleListener
    public void on(AccountBlocked event) {
        notifications.lock();
        notifications.deleteBetween(event.blockerId(), event.blockedId());
    }

    @ApplicationModuleListener
    public void on(StatusThreadsMerged event) {
        notifications.lock();
        conversations.reconcile(event.previousId(), event.threadId());
    }
}
