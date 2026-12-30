package dev.biribiri.elysium.graph;

import dev.biribiri.elysium.actor.Actor;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.actor.IdPage;
import dev.biribiri.elysium.actor.ProfileService;
import dev.biribiri.elysium.graph.internal.AccountEndorsementRepository;
import dev.biribiri.elysium.graph.internal.AccountMemoRepository;
import dev.biribiri.elysium.graph.internal.BlockRepository;
import dev.biribiri.elysium.graph.internal.FollowRepository;
import dev.biribiri.elysium.graph.internal.MuteRepository;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * Who follows whom. A follow can be identified by the activity that created it, which other servers refer to when they undo
 * it.
 *
 * <p>Activities can be processed in any order, and a delivery can be retried, so what counts is when each activity first
 * arrived. An {@code Undo} covers its {@code Follow}, and any that first arrived before it. It's remembered for a while,
 * because a job or a retry of one of those can still come afterward. A {@code Follow} that first arrives later is a new
 * request, so it stands.
 *
 * <p>A local account's follow of a remote account is identified by the {@code Follow} sent for it, which has a new ID for each
 * request. Answers come from the followed actor, and only name that ID or the two actors, so none of the timing above is
 * needed: an answer to a request that's been withdrawn finds nothing to change.
 */
@Service
public class FollowService {

    private static final int REMOVAL_BATCH_SIZE = 1000;

    private final FollowRepository follows;
    private final BlockRepository blocks;
    private final MuteRepository mutes;
    private final AccountMemoRepository memos;
    private final AccountEndorsementRepository endorsements;
    private final ActorService actors;
    private final ProfileService profiles;
    private final ApplicationEventPublisher events;
    private final FollowSeverances severances;

    FollowService(FollowRepository follows, BlockRepository blocks, MuteRepository mutes, AccountMemoRepository memos,
                  AccountEndorsementRepository endorsements, ActorService actors, ProfileService profiles, ApplicationEventPublisher events,
                  FollowSeverances severances) {
        this.memos = memos;
        this.endorsements = endorsements;
        this.follows = follows;
        this.blocks = blocks;
        this.mutes = mutes;
        this.actors = actors;
        this.profiles = profiles;
        this.events = events;
        this.severances = severances;
    }

    /**
     * Makes a local account follow another account. A local account is followed straight away, unless it approves its
     * followers by hand, when the request waits for it and {@link FollowRequestReceived} is published. That's not so if it
     * approves requests from accounts it follows, and follows this one. An account on another server has to answer first,
     * so the follow waits for that, and {@link FollowRequested} is published so that it's asked. Asking it again
     * while it's waiting with no options publishes that again, as its server may have lost the request, while asking with
     * options only changes them, so that changing them doesn't send the request again. Following an account already
     * followed or asked only changes the options given, as on Mastodon.
     *
     * <p>The caller checks that both accounts can take part, since this has no view of instance domain blocks.
     *
     * @param follower a local account
     * @param followed any other account
     * @throws FollowNotAllowedException if either blocks the other, or the follower has blocked the other's server
     */
    @Transactional
    public void follow(Actor follower, Actor followed, FollowOptions options) {
        follow(follower, followed, options, false);
    }

    /**
     * Like {@link #follow(Actor, Actor, FollowOptions)}, for a follower that was accepted by {@code fromId}, the account
     * that moved to {@code followed}. A local account is then followed straight away, and a request already waiting for
     * it is approved, since it chose to take on the old account's followers, as on Mastodon.
     *
     * @return false if the follower no longer follows {@code fromId}, and nothing was changed
     */
    @Transactional
    boolean followAfterMove(Actor follower, UUID fromId, Actor followed, FollowOptions options) {
        // The follower can unfollow the old account after the move's job listed it, and mustn't then be let past the
        // new account's approval. The old pair's lock holds off that unfollow until this transaction ends.
        follows.lock(pairKey(follower.uri().toString(), fromId));
        if (!follows.isFollowing(follower.id(), fromId)) {
            return false;
        }
        follow(follower, followed, options, true);
        return true;
    }

    private void follow(Actor follower, Actor followed, FollowOptions options, boolean moved) {
        if (follower.id().equals(followed.id())) {
            throw new IllegalArgumentException("An account can't follow itself");
        }
        // The same lock as BlockService takes, so that a block can't miss a follow made while it's being saved.
        follows.lock(pairKey(follower.uri().toString(), followed.id()));
        if (blocks.refuses(follower.id(), followed.id()) || blocks.refuses(followed.id(), follower.id())) {
            throw new FollowNotAllowedException();
        }
        var existing = follows.findByPair(follower.id(), followed.id());
        var local = actors.isLocal(followed);
        if (existing.isPresent()) {
            follows.updateOptions(follower.id(), followed.id(), options);
            if (moved && local && !existing.get().accepted()) {
                authorizeLocked(follower, followed.id());
            }
            if (!existing.get().accepted() && !local && options.equals(FollowOptions.NONE)) {
                var activityUri = Objects.requireNonNull(existing.get().activityUri(),
                        "A local account's follow of a remote one has a Follow behind it");
                events.publishEvent(new FollowRequested(follower.id(), followed.id(), activityUri, Instant.now()));
            }
            return;
        }
        var id = UUID.randomUUID();
        if (local) {
            var approved = moved || !waitsForApproval(follower.id(), followed.id());
            if (follows.insertOutgoing(id, follower.id(), followed.id(), null, approved, options)) {
                events.publishEvent(approved
                        ? new FollowEstablished(id, follower.id(), followed.id())
                        : new FollowRequestReceived(id, follower.id(), followed.id()));
            }
            return;
        }
        var activityUri = followActivityUri(follower, id);
        follows.insertOutgoing(id, follower.id(), followed.id(), activityUri, false, options);
        events.publishEvent(new FollowRequested(follower.id(), followed.id(), activityUri, Instant.now()));
    }

    /**
     * Follows with the default options, or leaves an existing follow's as they are.
     *
     * @see #follow(Actor, Actor, FollowOptions)
     */
    @Transactional
    public void follow(Actor follower, Actor followed) {
        follow(follower, followed, FollowOptions.NONE);
    }

    /**
     * @return the options of a follow, or of a request that's waiting, if there is one
     */
    public Optional<FollowOptions> options(UUID followerId, UUID followedId) {
        return follows.findOptions(followerId, followedId);
    }

    /**
     * @return the active local accounts that follow this one, have been accepted, and asked to be notified of its statuses
     */
    public List<UUID> notifiedFollowerIds(UUID followedId) {
        return follows.findNotifiedFollowerIds(followedId);
    }

    /**
     * The {@code id} of the {@code Follow} sent for a follow. Each follow gets a new one, so that an answer to an earlier
     * request can't be taken for an answer to this one.
     */
    private static String followActivityUri(Actor follower, UUID followId) {
        return follower.uri() + "#follows/" + followId;
    }

    /**
     * Stops a local account following another account, or withdraws its request to. For an account on another server, this
     * publishes {@link FollowWithdrawn}, so that its server is told.
     *
     * @return whether there was a follow or request to remove
     */
    @Transactional
    public boolean unfollow(Actor follower, UUID followedId) {
        follows.lock(pairKey(follower.uri().toString(), followedId));
        return unfollowLocked(follower.id(), followedId);
    }

    /**
     * Like {@link #unfollow}, for a caller that holds the pair's lock.
     */
    boolean unfollowLocked(UUID followerId, UUID followedId) {
        var removed = follows.deletePair(followerId, followedId);
        // Only follows of remote accounts have an activity behind them, when the follower is local.
        removed.map(FollowRepository.Row::activityUri).ifPresent(activityUri ->
                events.publishEvent(new FollowWithdrawn(followerId, followedId, activityUri)));
        return removed.isPresent();
    }

    /**
     * Stops an account following a local account, as Mastodon's {@code remove_from_followers} does, and publishes
     * {@link FollowerRemoved}. A request that's still waiting is left for the user to answer, as on Mastodon, since
     * rejecting one tells the follower's server differently.
     *
     * @param followed a local account
     * @return whether the account was following it
     */
    @Transactional
    public boolean removeFollower(Actor followed, Actor follower) {
        follows.lock(pairKey(follower.uri().toString(), followed.id()));
        if (!follows.isFollowing(follower.id(), followed.id())) {
            return false;
        }
        removeFollowerLocked(follower, followed.id());
        return true;
    }

    /**
     * Removes a follower of a local account, or its request to follow, for a caller that holds the pair's lock. A repeat of
     * the same {@code Follow} is then ignored, as one that was refused is.
     *
     * @return whether it was a follower, rather than only asking to be
     */
    boolean removeFollowerLocked(Actor follower, UUID followedId) {
        var removed = follows.deletePair(follower.id(), followedId);
        removed.ifPresent(row -> {
            if (row.activityUri() != null) {
                follows.markUndone(row.activityUri(), follower.uri().toString(), Instant.now());
            }
            events.publishEvent(new FollowerRemoved(row.id(), follower.id(), followedId, row.activityUri()));
        });
        return removed.filter(FollowRepository.Row::accepted).isPresent();
    }

    /**
     * Removes a remote actor's follow of a local account, or its request to follow, without telling its server, which
     * already knows. An older {@code Follow} handled later can't add it back. This is for a caller that holds the pair's
     * lock.
     *
     * @param arrivedBy when what removes it arrived
     * @return the follow that was removed, if any
     */
    Optional<Removed> coverLocked(String followerUri, UUID followedId, Instant arrivedBy) {
        return cover(followerUri, followedId, arrivedBy);
    }

    /**
     * Whether a follow by a local account still has this activity behind it, so that a {@code Follow} queued for an earlier
     * request isn't sent.
     */
    public boolean isRequestCurrent(UUID followerId, UUID followedId, String activityUri) {
        return follows.existsOutgoing(followerId, followedId, activityUri);
    }

    /**
     * Applies an {@code Accept} from an account on another server, of a {@code Follow} sent from here.
     *
     * @param followedId the remote account that sent the {@code Accept}
     * @param activityUri the {@code Follow} it names
     * @return whether a follow was waiting for this
     */
    @Transactional
    public boolean acceptRequest(UUID followedId, String activityUri) {
        var follower = follows.acceptOutgoing(followedId, activityUri);
        follower.ifPresent(id -> events.publishEvent(new FollowAccepted(id, followedId)));
        return follower.isPresent();
    }

    /**
     * Like {@link #acceptRequest(UUID, String)}, for an {@code Accept} that doesn't say which {@code Follow} it's for.
     */
    @Transactional
    public boolean acceptRequestFrom(UUID followerId, UUID followedId) {
        var accepted = follows.acceptOutgoing(followerId, followedId);
        if (accepted) {
            events.publishEvent(new FollowAccepted(followerId, followedId));
        }
        return accepted;
    }

    /**
     * Applies a {@code Reject} from an account on another server, which removes the follow, whether or not it was accepted.
     *
     * @param followedId  the remote account that sent the {@code Reject}
     * @param activityUri the {@code Follow} it names
     * @return whether a follow was removed
     */
    @Transactional
    public boolean rejectRequest(UUID followedId, String activityUri) {
        return follows.deleteOutgoing(followedId, activityUri);
    }

    /**
     * Like {@link #rejectRequest(UUID, String)}, for a {@code Reject} that doesn't say which {@code Follow} it's for.
     */
    @Transactional
    public boolean rejectRequestFrom(Actor follower, UUID followedId) {
        follows.lock(pairKey(follower.uri().toString(), followedId));
        return follows.deletePair(follower.id(), followedId).isPresent();
    }

    /**
     * Lists a local account's follows of accounts on other servers, and its requests to follow them, so that they can be
     * withdrawn when the account is deleted.
     */
    public List<SentFollow> sentBy(UUID followerId) {
        return follows.findSent(followerId);
    }

    /**
     * @return the accounts this one follows and has been accepted by, including suspended ones
     */
    public List<UUID> followedIds(UUID followerId) {
        return follows.findFollowedIds(followerId);
    }

    /**
     * @param prefix the start of their usernames, ignoring case
     * @return a page of the active accounts this one follows and has been accepted by, whose usernames start with this
     */
    public List<UUID> followedIdsByUsernamePrefix(UUID followerId, String prefix, int limit, int offset) {
        return follows.findFollowedIdsByUsernamePrefix(followerId, prefix, limit, offset);
    }

    /**
     * Whether one account follows another, and has been accepted.
     */
    public boolean isFollowing(UUID followerId, UUID followedId) {
        return follows.isFollowing(followerId, followedId);
    }

    /**
     * Whether one account follows another, and did already at this time. These are the followers that a followers-only
     * status posted then was sent to, through {@link #followerInboxesAsOf}.
     */
    public boolean wasFollowingAsOf(UUID followerId, UUID followedId, Instant time) {
        return follows.wasFollowingAsOf(followerId, followedId, time);
    }

    /**
     * Whether any account on this server followed another, and did already at this time, so that a followers-only status
     * posted then was sent to that server.
     *
     * @param domain an actor's own domain, as {@code actor.domain} has it
     */
    public boolean anyFollowerOnDomainAsOf(String domain, UUID followedId, Instant time) {
        return follows.anyFollowerOnDomainAsOf(domain, followedId, time);
    }

    /**
     * @return how the viewer is related to each of these accounts, in the same order
     */
    public List<Relationship> relationships(UUID viewerId, List<UUID> otherIds) {
        var outgoing = new HashMap<UUID, FollowRepository.Pair>();
        var incoming = new HashMap<UUID, Boolean>();
        for (var pair : follows.findPairsWith(viewerId, otherIds)) {
            if (pair.followerId().equals(viewerId)) {
                outgoing.put(pair.followedId(), pair);
            } else {
                incoming.put(pair.followerId(), pair.accepted());
            }
        }
        var blocking = new HashSet<UUID>();
        var blockedBy = new HashSet<UUID>();
        for (var block : blocks.findPairsWith(viewerId, otherIds)) {
            if (block.accountId().equals(viewerId)) {
                blocking.add(block.targetId());
            } else {
                blockedBy.add(block.accountId());
            }
        }
        var muted = mutes.findCurrent(viewerId, otherIds);
        var domainBlocked = blocks.domainBlockedAmong(viewerId, otherIds);
        var memoTexts = memos.find(viewerId, otherIds);
        var endorsed = endorsements.find(viewerId, otherIds);
        return otherIds.stream().map(other -> {
            var mute = muted.get(other);
            var follow = outgoing.get(other);
            return new Relationship(
                    other,
                    follow != null && follow.accepted(),
                    follow != null && !follow.accepted(),
                    follow != null && follow.showReblogs(),
                    follow != null && follow.notifies(),
                    follow == null ? List.of() : follow.languages(),
                    Boolean.TRUE.equals(incoming.get(other)),
                    Boolean.FALSE.equals(incoming.get(other)),
                    blocking.contains(other),
                    blockedBy.contains(other),
                    mute != null,
                    mute != null && mute.notifications(),
                    mute == null ? null : mute.expiresAt(),
                    domainBlocked.contains(other),
                    endorsed.contains(other),
                    memoTexts.getOrDefault(other, ""));
        }).toList();
    }

    /**
     * Lists the requests waiting for a local account to approve them, newest first, leaving out suspended and deleted
     * followers.
     */
    public List<FollowEntry> requests(UUID followedId, IdPage page) {
        return follows.findRequestPage(followedId, page);
    }

    /**
     * Counts the requests waiting for a local account to approve them, leaving out suspended and deleted followers.
     */
    public long countRequests(UUID followedId) {
        return follows.countRequests(followedId);
    }

    /**
     * Approves a request to follow a local account, and publishes {@link FollowRequestAuthorized} so that the follower's
     * server is told.
     *
     * @return whether a request was waiting
     */
    @Transactional
    public boolean authorize(Actor follower, UUID followedId) {
        follows.lock(pairKey(follower.uri().toString(), followedId));
        return authorizeLocked(follower, followedId);
    }

    /**
     * Like {@link #authorize}, unless the request would wait for the account's approval if it arrived now. That's read in
     * the same transaction, after the same lock as {@link #receive}, so an account that locks itself again stops any more
     * from being approved.
     *
     * A limited follower's request is left waiting, since it would wait anyway.
     *
     * @return false if the account approves requests by hand again, and nothing was changed
     */
    @Transactional
    public boolean authorizeUnlessLocked(Actor follower, UUID followedId) {
        follows.lock(pairKey(follower.uri().toString(), followedId));
        if (waitsForApproval(follower.id(), followedId)) {
            // Only the account's setting stops the requests after this one from being approved.
            return !profiles.lockFollowerApproval(followedId).byHand();
        }
        authorizeLocked(follower, followedId);
        return true;
    }

    /**
     * Like {@link #authorize}, if the account follows the requester and approves requests from accounts it follows. That's
     * read under the same locks as {@link #authorizeUnlessLocked}, so an account that turns the setting off again stops any
     * more from being approved.
     *
     * @return false if the account no longer approves requests from accounts it follows, and nothing was changed
     */
    @Transactional
    public boolean authorizeIfFollowed(Actor follower, UUID followedId) {
        follows.lock(pairKey(follower.uri().toString(), followedId));
        if (!profiles.lockFollowerApproval(followedId).exceptFollowed()) {
            return false;
        }
        if (follows.isFollowing(followedId, follower.id())) {
            authorizeLocked(follower, followedId);
        }
        return true;
    }

    /**
     * Whether a request to follow a local account waits for its approval, holding the account's settings until the
     * caller's transaction ends. The reverse pair's lock isn't taken, since two accounts asking to follow each other at once
     * would take the two pair locks in opposite orders. So an unfollow at the same moment can let a request through, as it
     * would have if the request had arrived a moment earlier.
     *
     * <p>A limited follower waits even for an account that doesn't approve by hand, as on Mastodon, unless the account
     * already follows it, which shows that it wants to see it.
     */
    private boolean waitsForApproval(UUID followerId, UUID followedId) {
        var approval = profiles.lockFollowerApproval(followedId);
        if (!approval.byHand()) {
            return follows.isLimited(followerId) && !follows.isFollowing(followedId, followerId);
        }
        return !(approval.exceptFollowed() && follows.isFollowing(followedId, followerId));
    }

    private boolean authorizeLocked(Actor follower, UUID followedId) {
        var authorized = follows.authorize(follower.id(), followedId);
        authorized.ifPresent(row -> events.publishEvent(
                new FollowRequestAuthorized(row.id(), follower.id(), followedId, row.activityUri())));
        return authorized.isPresent();
    }

    /**
     * Refuses a request to follow a local account, and publishes {@link FollowRequestRejected} so that the follower's
     * server is told. A repeat of the same {@code Follow} is then ignored for as long as an undone one is, while one with a
     * new ID is a new request.
     *
     * @return whether a request was waiting
     */
    @Transactional
    public boolean reject(Actor follower, UUID followedId) {
        var followerUri = follower.uri().toString();
        follows.lock(pairKey(followerUri, followedId));
        var removed = follows.deletePending(follower.id(), followedId);
        removed.ifPresent(row -> {
            if (row.activityUri() != null) {
                follows.markUndone(row.activityUri(), followerUri, Instant.now());
            }
            events.publishEvent(new FollowRequestRejected(follower.id(), followedId, row.activityUri()));
        });
        return removed.isPresent();
    }

    /**
     * Lists who's waiting for a local account to approve their requests, in batches, so that they can all be approved.
     *
     * @param after only return followers whose IDs sort after this one, in PostgreSQL's order
     */
    public List<UUID> requesterIds(UUID followedId, UUID after, int limit) {
        return follows.findRequesterIds(followedId, after, limit);
    }

    /**
     * Whether a follow is still accepted through this activity, so that an {@code Accept} queued for an earlier request isn't
     * sent.
     */
    public boolean isAcceptedThrough(UUID followerId, UUID followedId, String activityUri) {
        return follows.isAcceptedThrough(followerId, followedId, activityUri);
    }

    /**
     * Lists an account's accepted followers, newest first, leaving out suspended and deleted ones.
     */
    public List<FollowEntry> followers(UUID actorId, IdPage page) {
        return follows.findPage(actorId, true, page);
    }

    /**
     * Lists the accounts that an account follows and has been accepted by, newest first, leaving out suspended and deleted
     * ones.
     */
    public List<FollowEntry> following(UUID actorId, IdPage page) {
        return follows.findPage(actorId, false, page);
    }

    /**
     * Finds who among the accounts a viewer follows also follows each of these accounts, as clients show on a profile.
     * Both follows have to be accepted, and suspended and deleted followers are left out. Whether an account's followers
     * may be shown is up to the caller.
     *
     * @return the followers of each account that has any, the most recent follow of it first
     */
    public Map<UUID, List<UUID>> followersFollowedBy(UUID viewerId, Collection<UUID> actorIds) {
        return follows.findFollowersFollowedBy(viewerId, actorIds);
    }

    /**
     * Counts accepted follows to and from each of these accounts, leaving out suspended and deleted actors.
     *
     * @return an entry for each account
     */
    public Map<UUID, FollowCounts> countsFor(Collection<UUID> actorIds) {
        return follows.countFor(actorIds);
    }

    /**
     * Counts an account's accepted followers, leaving out suspended and deleted ones.
     */
    public long countFollowers(UUID actorId) {
        return follows.count(List.of(actorId), true).getOrDefault(actorId, 0L);
    }

    /**
     * Counts the accounts that an account follows and has been accepted by, leaving out suspended and deleted ones.
     */
    public long countFollowing(UUID actorId) {
        return follows.count(List.of(actorId), false).getOrDefault(actorId, 0L);
    }

    /**
     * Stores a request to follow a local account, unless it's been undone, or the follow already comes from an activity
     * that first arrived later. It's accepted, unless the account approves its followers by hand and doesn't already have
     * this follower, when it waits for the account. That's not so if it approves requests from accounts it follows, and
     * follows this one. This takes part in the caller's transaction, so that the caller can save its answer along with it.
     *
     * <p>A request from an actor the account blocks, or from a server it blocks, is {@link Refused}, and nothing is stored,
     * so that the same request can succeed once the block is lifted.
     *
     * @return what happened if this activity is now the one behind the follow, or empty if nothing changed
     * @throws org.springframework.transaction.IllegalTransactionStateException if there's no transaction
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Received> receive(UUID followerId, URI followerUri, UUID followedId, String activityUri, Arrival arrival) {
        var follower = followerUri.toString();
        // The caller checks wasUndone before fetching anything, but an Undo can run after that, or be running right now.
        // Without the locks, neither transaction would see what the other one is doing. They're always taken in this order,
        // and blocking a server takes the first, so that a follower it removes can't be added while it's being saved.
        follows.lock(serverBlockKey(followedId));
        follows.lock(pairKey(follower, followedId));
        follows.lock(activityUri);
        if (wasUndone(activityUri, follower, followedId, arrival)) {
            return Optional.empty();
        }
        if (blocks.refuses(followedId, followerId)) {
            return Optional.of(new Refused());
        }
        var existing = follows.findByPair(followerId, followedId);
        if (existing.isPresent() && existing.get().activityAt().isAfter(arrival.first())) {
            return Optional.empty();
        }
        var waiting = existing.isEmpty() || !existing.get().accepted();
        if (waiting && waitsForApproval(followerId, followedId)) {
            follows.savePending(followerId, followedId, activityUri, arrival.first());
            if (existing.isEmpty()) {
                var saved = follows.findByPair(followerId, followedId).orElseThrow();
                events.publishEvent(new FollowRequestReceived(saved.id(), followerId, followedId));
            }
            return Optional.of(new Pending());
        }
        follows.saveAccepted(followerId, followedId, activityUri, arrival.first());
        if (waiting) {
            var saved = follows.findByPair(followerId, followedId).orElseThrow();
            events.publishEvent(new FollowEstablished(saved.id(), followerId, followedId));
        }
        return Optional.of(new Accepted(existing
                .map(FollowRepository.Row::activityUri)
                .filter(previous -> !previous.equals(activityUri))));
    }

    /**
     * Whether an activity has been undone. {@link #receive} checks too, so this is only for avoiding unnecessary work.
     */
    public boolean wasUndone(String activityUri, String followerUri, UUID followedId, Arrival arrival) {
        // By first arrival, because a repeat of a Follow that was undone is a retry and not a new request. Servers make a new
        // ID for a new request.
        return follows.isUndone(activityUri, followerUri)
                || follows.isPairUndone(followerUri, followedId, arrival.first());
    }

    /**
     * Applies an {@code Undo} that names the activity behind a follow.
     *
     * @param followedId who the activity was a follow of, if that's known. This removes any follow between the two actors
     *                   that first arrived before the {@code Undo}, if the activity itself isn't known.
     * @param arrival    when the activity arrived, if that's known. It may not have arrived yet.
     * @param undoAt     when the {@code Undo} arrived
     * @return the follows that were removed
     */
    @Transactional
    public List<Removed> undo(
            String followerUri, Optional<UUID> followedId, String activityUri, Optional<Arrival> arrival, Instant undoAt) {
        var follower = actors.findByUri(URI.create(followerUri));
        var stored = follower.map(actor -> follows.findByActivity(actor.id(), activityUri)).orElse(List.of());
        // The activity can be a reused ID's Follow of another account that hasn't been handled yet, which no row shows.
        var unstored = followedId.filter(id -> stored.stream().noneMatch(row -> row.followedId().equals(id)));
        // In one order, so that two of these can't each hold a pair the other is waiting for.
        Stream.concat(stored.stream().map(FollowRepository.Row::followedId), unstored.stream())
                .sorted()
                .forEach(id -> follows.lock(pairKey(followerUri, id)));
        follows.lock(activityUri);

        var removed = new ArrayList<Removed>();
        // Each row is timed by itself rather than by the stored activity, since a reused ID's stored activity is only the
        // last Follow that had it.
        if (stored.stream().anyMatch(row -> row.activityAt().isAfter(undoAt))) {
            // The Undo got here first, so nothing else says what it covers. Only this activity can be stopped.
            follows.markUndone(activityUri, followerUri, undoAt);
        }
        for (var row : stored) {
            if (row.activityAt().isAfter(undoAt)) {
                if (follows.deleteByActivity(follower.get().id(), row.followedId(), activityUri)) {
                    removed.add(new Removed(row.followedId(), activityUri));
                }
            } else {
                // A Follow that first arrived after this one is a newer follow, even if this one was repeated after that.
                cover(followerUri, row.followedId(), row.activityAt()).ifPresent(removed::add);
            }
        }
        if (stored.isEmpty() || unstored.isPresent()) {
            removed.addAll(undoUnstored(follower, followerUri, unstored, activityUri, arrival, undoAt));
        }
        return removed;
    }

    /**
     * Undoes an activity that no follow here shows yet. The caller holds the locks.
     */
    private List<Removed> undoUnstored(Optional<Actor> follower, String followerUri, Optional<UUID> followedId,
                                       String activityUri, Optional<Arrival> arrival, Instant undoAt) {
        // Stored activities are eventually cleaned up, long before an account stops following someone.
        if (arrival.isEmpty() && followedId.isPresent()) {
            // Either the Follow hasn't arrived, or this isn't the ID that it has here, since a server can make a new one. The
            // actor has still stopped following, and staying a follower by mistake is worse than losing one.
            follows.markUndone(activityUri, followerUri, undoAt);
            return cover(followerUri, followedId.get(), undoAt).stream().toList();
        }
        if (arrival.isEmpty() || arrival.get().first().isAfter(undoAt)) {
            // The Undo got here first, so nothing else says what it covers. Only this activity can be stopped.
            follows.markUndone(activityUri, followerUri, undoAt);
            // A follow from it can have been saved since it was looked for, before the lock was taken.
            return follower.map(actor -> follows.deleteByActivity(actor.id(), activityUri)).orElse(List.of()).stream()
                    .map(followedActor -> new Removed(followedActor, activityUri))
                    .toList();
        }
        if (followedId.isEmpty()) {
            return List.of();
        }
        // A Follow that first arrived after this one is a newer follow, even if this one was repeated after that.
        return cover(followerUri, followedId.get(), arrival.get().first()).stream().toList();
    }

    /**
     * Applies an {@code Undo} that doesn't say which activity created a follow, which covers all that first arrived before
     * it. Nothing can tell one that first arrives afterward from a new request to follow.
     *
     * @param undoAt when the {@code Undo} arrived
     * @return the follow that was removed, if any
     */
    @Transactional
    public Optional<Removed> undoPair(String followerUri, UUID followedId, Instant undoAt) {
        follows.lock(pairKey(followerUri, followedId));
        return cover(followerUri, followedId, undoAt);
    }

    /**
     * Where to deliver something to an actor's remote followers, with one inbox for followers that share one.
     */
    public List<URI> followerInboxes(UUID followedId) {
        return follows.findFollowerInboxes(followedId);
    }

    /**
     * @return the local accounts that follow an actor and are neither suspended nor deleted
     */
    public List<UUID> localFollowerIds(URI followedUri) {
        return follows.findLocalFollowerIds(followedUri);
    }

    /**
     * @return the local account that's neither suspended nor deleted and has followed the actor the longest, which is the
     * one most likely to have been sent everything the actor has posted to its followers
     */
    public Optional<UUID> earliestLocalFollower(URI followedUri) {
        return follows.findEarliestLocalFollowerId(followedUri);
    }

    /**
     * @param domain a remote actor's host, plus its port if it isn't the default, as actors' domains are stored
     * @return whether a local account that's neither suspended nor deleted follows any actor on that domain
     */
    public boolean hasLocalFollowersOn(String domain) {
        return follows.hasLocalFollowersOn(domain);
    }

    /**
     * @return whether a local account that's neither suspended nor deleted follows the actor
     */
    public boolean hasLocalFollowers(URI followedUri) {
        return follows.hasLocalFollowers(followedUri);
    }

    /**
     * Like {@link #followerInboxes}, leaving out actors who started following after this time.
     */
    public List<URI> followerInboxesAsOf(UUID followedId, Instant time) {
        return follows.findFollowerInboxesAsOf(followedId, time);
    }

    /**
     * @return the remote actors that follow an account
     */
    public List<UUID> remoteFollowerIds(UUID followedId) {
        return follows.findRemoteFollowerIds(followedId, null);
    }

    /**
     * Like {@link #remoteFollowerIds}, leaving out actors who started following after this time. These are who a
     * followers-only status posted then is sent to.
     */
    public List<UUID> remoteFollowerIdsAsOf(UUID followedId, Instant time) {
        return follows.findRemoteFollowerIds(followedId, time);
    }

    /**
     * Removes all follows to and from a domain's remote actors. Each batch of actors commits by itself, so that removing a
     * lot of them doesn't hold one long transaction.
     *
     * <p>What local accounts lost to a domain block is recorded for {@link FollowSeverances#announce}. Nobody is told of
     * what allowlist mode ends, as on Mastodon, since turning it on can cut off every server at once.
     *
     * @param domain a domain from {@link ActorService#remoteDomains}
     */
    public void removeForDomain(String domain) {
        var block = severances.blockCovering(domain);
        var after = new UUID(0, 0);
        List<UUID> actorIds;
        do {
            actorIds = follows.findRemoteActorIds(domain, after, REMOVAL_BATCH_SIZE);
            if (!actorIds.isEmpty()) {
                if (block.isPresent()) {
                    severances.sever(actorIds, FollowSeverance.Cause.DOMAIN_BLOCK, block.get());
                } else {
                    follows.deleteForActors(actorIds);
                }
                after = actorIds.getLast();
            }
        } while (actorIds.size() == REMOVAL_BATCH_SIZE);
    }

    /**
     * Removes all follows to and from an actor.
     */
    public void removeForActor(UUID actorId) {
        follows.deleteForActors(List.of(actorId));
    }

    /**
     * Removes all follows to and from a suspended remote actor, and records what local accounts lost for
     * {@link FollowSeverances#announce}.
     */
    void severForSuspended(UUID actorId) {
        actors.findById(actorId).ifPresent(actor -> severances.sever(
                List.of(actorId), FollowSeverance.Cause.ACCOUNT_SUSPENSION, actor.address()));
    }

    private Optional<Removed> cover(String followerUri, UUID followedId, Instant arrivedBy) {
        follows.markPairUndone(followerUri, followedId, arrivedBy);
        return actors.findByUri(URI.create(followerUri))
                .flatMap(follower -> follows.deleteByPair(follower.id(), followedId, arrivedBy))
                .map(activityUri -> new Removed(followedId, activityUri));
    }

    /**
     * The lock on the follows from one actor to another.
     */
    static String pairKey(String followerUri, UUID followedId) {
        return followerUri + "\n" + followedId;
    }

    /**
     * The lock on a local account's server blocks, which is taken before any of the pair locks.
     */
    static String serverBlockKey(UUID accountId) {
        return "server blocks\n" + accountId;
    }

    /**
     * When an activity arrived. These differ if it was repeated.
     */
    public record Arrival(Instant first, Instant last) {
    }

    /**
     * What a request to follow did.
     */
    public sealed interface Received {
    }

    /**
     * The follow is accepted, and its {@code Follow} should be answered with an {@code Accept}.
     *
     * @param replacedActivity the activity that was behind the follow until now, if there was a different one
     */
    public record Accepted(Optional<String> replacedActivity) implements Received {
    }

    /**
     * The request waits for the account followed to approve it, and gets no answer until then.
     */
    public record Pending() implements Received {
    }

    /**
     * The account followed blocks the follower or its server, so the request should be answered with a {@code Reject}.
     */
    public record Refused() implements Received {
    }

    public record Removed(UUID followedId, String activityUri) {
    }
}
