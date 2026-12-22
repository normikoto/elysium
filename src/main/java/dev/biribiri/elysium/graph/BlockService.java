package dev.biribiri.elysium.graph;

import dev.biribiri.elysium.actor.Actor;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.actor.IdPage;
import dev.biribiri.elysium.graph.internal.BlockRepository;
import dev.biribiri.elysium.graph.internal.FollowRepository;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.net.URI;
import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Map;
import java.util.HashMap;
import java.util.Set;
import java.util.UUID;

/**
 * Blocks of one account by another. A local account's block is sent to a remote target's server, and a remote actor's block
 * of a local account is kept so that it can be honored here. Either way, a block ends the follows between the two, and stops
 * either following the other until it's lifted. A local account's block can also expire: it's ignored from then on, and
 * {@link #removeExpired} lifts it soon after, so that the other server is told.
 *
 * <p>Inbound blocks are ordered by when each activity first arrived, as follows are: an {@code Undo} covers its
 * {@code Block}, and any that first arrived before it, and it's remembered for a while in case one of those is handled
 * afterward.
 */
@Service
public class BlockService {

    private static final int REMOVAL_BATCH_SIZE = 1000;
    private static final int EXPIRY_BATCH_SIZE = 100;

    private final BlockRepository blocks;
    private final FollowRepository followRows;
    private final FollowService follows;
    private final ActorService actors;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate transaction;

    BlockService(BlockRepository blocks, FollowRepository followRows, FollowService follows, ActorService actors,
                 ApplicationEventPublisher events, PlatformTransactionManager transactionManager) {
        this.blocks = blocks;
        this.followRows = followRows;
        this.follows = follows;
        this.actors = actors;
        this.events = events;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    /**
     * Makes a local account block another, which removes the follows between them, and publishes
     * {@link AccountBlocked}. Blocking an account already blocked does nothing, so that block keeps its end.
     *
     * @param blocker a local account
     */
    @Transactional
    public void block(Actor blocker, Actor target) {
        save(blocker, target, null, false);
    }

    /**
     * Like {@link #block(Actor, Actor)}, but changes when the block of an account already blocked ends.
     *
     * @param expiresAt when the block ends, or empty if it doesn't
     */
    @Transactional
    public void block(Actor blocker, Actor target, Optional<Instant> expiresAt) {
        save(blocker, target, expiresAt.orElse(null), true);
    }

    /**
     * Like {@link #block(Actor, Actor)}, with an end that only a new block gets.
     *
     * @param expiresAt null if the block doesn't end
     */
    @Transactional
    void blockIfNotBlocked(Actor blocker, Actor target, @Nullable Instant expiresAt) {
        save(blocker, target, expiresAt, false);
    }

    private void save(Actor blocker, Actor target, @Nullable Instant expiresAt, boolean replacesEnd) {
        if (blocker.id().equals(target.id())) {
            throw new IllegalArgumentException("An account can't block itself");
        }
        lockPair(blocker, target);
        var existing = blocks.findByPair(blocker.id(), target.id());
        var now = Instant.now();
        if (existing.isPresent() && (existing.get().expiresAt() == null || existing.get().expiresAt().isAfter(now))) {
            if (replacesEnd) {
                blocks.changeExpiry(existing.get().id(), expiresAt);
            }
            return;
        }
        String activityUri;
        if (existing.isPresent()) {
            // The other server hasn't been told that this one expired, so its Block still stands there. A new Block would
            // need an Undo of this one too, which could arrive last, and some servers would then lift the new one.
            activityUri = existing.get().activityUri();
            blocks.renew(existing.get().id(), expiresAt);
        } else {
            activityUri = blocker.uri() + "#blocks/" + UUID.randomUUID();
            blocks.insert(blocker.id(), target.id(), activityUri, now, expiresAt);
        }
        follows.unfollowLocked(blocker.id(), target.id());
        follows.removeFollowerLocked(target, blocker.id());
        events.publishEvent(new AccountBlocked(blocker.id(), target.id(), activityUri));
    }

    /**
     * Lifts a local account's block, whatever state the other account is in, and publishes {@link AccountUnblocked}.
     *
     * @return whether there was a block
     */
    @Transactional
    public boolean unblock(Actor blocker, UUID targetId) {
        var target = actors.findById(targetId);
        if (target.isEmpty()) {
            return false;
        }
        lockPair(blocker, target.get());
        var removed = blocks.deletePair(blocker.id(), targetId);
        removed.ifPresent(row -> events.publishEvent(new AccountUnblocked(blocker.id(), targetId, row.activityUri())));
        return removed.isPresent();
    }

    /**
     * Lifts the blocks that have expired, publishing {@link AccountUnblocked} for each. Each is lifted in a transaction of
     * its own, so that a pair's locks are only held briefly.
     *
     * @return how many were lifted
     */
    public int removeExpired() {
        var total = 0;
        int found;
        int removed;
        do {
            var batch = blocks.findExpired(EXPIRY_BATCH_SIZE);
            found = batch.size();
            removed = 0;
            for (var block : batch) {
                if (Boolean.TRUE.equals(transaction.execute(tx -> removeIfExpired(block)))) {
                    removed++;
                }
            }
            total += removed;
            // Stops if nothing could be removed, rather than finding the same blocks forever.
        } while (found == EXPIRY_BATCH_SIZE && removed > 0);
        return total;
    }

    private boolean removeIfExpired(BlockRepository.Row block) {
        var blocker = actors.findById(block.accountId());
        var target = actors.findById(block.targetId());
        if (blocker.isEmpty() || target.isEmpty()) {
            return false;
        }
        lockPair(blocker.get(), target.get());
        if (!blocks.deleteIfExpired(block.id())) {
            return false;
        }
        events.publishEvent(new AccountUnblocked(block.accountId(), block.targetId(), block.activityUri()));
        return true;
    }

    /**
     * Whether a local account's block still has this activity behind it, and hasn't expired, so that a {@code Block}
     * queued for an earlier one isn't sent.
     */
    public boolean isCurrent(UUID blockerId, UUID blockedId, String activityUri) {
        return blocks.existsThrough(blockerId, blockedId, activityUri);
    }

    /**
     * @return those of the other accounts that the account blocks, or that block it
     */
    public Set<UUID> inBlockWith(UUID accountId, Collection<UUID> otherIds) {
        var found = new HashSet<UUID>();
        for (var block : blocks.findPairsWith(accountId, otherIds)) {
            found.add(block.accountId().equals(accountId) ? block.targetId() : block.accountId());
        }
        return found;
    }

    /**
     * @return those of the accounts that block the viewer, or that have blocked the viewer's server, so that the viewer
     * can't see what they post
     */
    public Set<UUID> refusing(UUID viewerId, Collection<UUID> accountIds) {
        return blocks.refusing(viewerId, accountIds);
    }

    /**
     * @return those of the accounts that block the sender, or that have blocked the sender's server, so that what it sends
     * isn't for them
     */
    public Set<UUID> refusingSender(Collection<UUID> accountIds, URI senderUri) {
        return blocks.refusingSender(accountIds, senderUri);
    }

    /**
     * Whether someone here would take what the sender sends about an actor: the actor itself, if it's local, or else one
     * of its local followers. A local actor's block isn't overruled by its followers, since what's sent concerns it.
     *
     * @param senderUri has to be stored, or this is {@code false}
     */
    public boolean isAcceptedThrough(URI actorUri, URI senderUri) {
        return blocks.isAcceptedThrough(actorUri, senderUri);
    }

    /**
     * @return those of the accounts whose posts a local viewer shouldn't see in threads: those either blocks, those the
     * viewer has muted, and those on servers the viewer has blocked
     */
    public Set<UUID> hiddenFrom(UUID viewerId, Collection<UUID> accountIds) {
        return blocks.hiddenAmong(viewerId, accountIds);
    }

    /**
     * Why the viewer has hidden each of these accounts, which Mastodon's API shows on a quote of one's status.
     *
     * @return an entry for each account the viewer has blocked, blocked the server of, or muted
     */
    public Map<UUID, Hiding> hidingReasons(UUID viewerId, Collection<UUID> accountIds) {
        var reasons = new HashMap<UUID, Hiding>();
        blocks.hidingReasons(viewerId, accountIds, HiddenAccounts.hidingReason("a")).forEach((id, reason) ->
                reasons.put(id, switch (reason) {
                    case "blocked" -> Hiding.BLOCKED;
                    case "domain_blocked" -> Hiding.DOMAIN_BLOCKED;
                    default -> Hiding.MUTED;
                }));
        return reasons;
    }

    public enum Hiding {
        BLOCKED, DOMAIN_BLOCKED, MUTED
    }

    /**
     * Lists the accounts a local account blocks, newest first, leaving out expired blocks and suspended and deleted
     * accounts.
     */
    public List<FollowEntry> blocked(UUID blockerId, IdPage page) {
        return blocks.findPage(blockerId, page);
    }

    /**
     * @return when the account's current blocks of these accounts end, leaving out those that don't
     */
    public Map<UUID, Instant> expiries(UUID accountId, Collection<UUID> targetIds) {
        return blocks.findExpiries(accountId, targetIds);
    }

    /**
     * Whether an inbound {@code Block} has been undone. {@link #receive} checks too, so this is only for avoiding
     * unnecessary work.
     */
    public boolean wasUndone(String activityUri, String blockerUri, UUID targetId, Instant firstArrival) {
        return blocks.isUndone(activityUri, blockerUri) || blocks.isPairUndone(blockerUri, targetId, firstArrival);
    }

    /**
     * Stores a remote actor's block of a local account, unless it's been undone, or the block already comes from an activity
     * that first arrived later. The actor's follow of the account is removed without telling its server, which knows, and
     * the account's follow of the actor is withdrawn, as Mastodon does.
     *
     * @param target a local account
     * @return the actor's follow of the account that was removed, whose {@code Accept} shouldn't be sent if it's waiting
     */
    @Transactional
    public Optional<FollowService.Removed> receive(Actor blocker, Actor target, String activityUri, Instant firstArrival) {
        var blockerUri = blocker.uri().toString();
        lockPair(blocker, target);
        followRows.lock(activityUri);
        if (wasUndone(activityUri, blockerUri, target.id(), firstArrival)) {
            return Optional.empty();
        }
        var existing = blocks.findByPair(blocker.id(), target.id());
        if (existing.isPresent()) {
            if (!existing.get().activityAt().isAfter(firstArrival)) {
                blocks.replaceActivity(existing.get().id(), activityUri, firstArrival);
            }
            return Optional.empty();
        }
        blocks.insert(blocker.id(), target.id(), activityUri, firstArrival, null);
        var removed = follows.coverLocked(blockerUri, target.id(), firstArrival);
        follows.unfollowLocked(target.id(), blocker.id());
        events.publishEvent(new AccountBlocked(blocker.id(), target.id(), activityUri));
        return removed;
    }

    /**
     * Applies an {@code Undo} of a remote actor's block. A known activity covers older blocks of the same account, as for
     * follows. An unknown one with a target covers those that arrived up to the {@code Undo}, and an ID alone covers only
     * itself.
     *
     * @param activityUri  the {@code Block}'s ID, or null if the {@code Undo} only names the two actors
     * @param target       the local account it blocked, if that's known
     * @param firstArrival when the {@code Block} first arrived, if that's known
     * @param undoAt       when the {@code Undo} arrived
     */
    @Transactional
    public void undo(String actorUri, @Nullable String activityUri, Optional<Actor> target, Optional<Instant> firstArrival,
                     Instant undoAt) {
        var blocker = actors.findByUri(URI.create(actorUri));
        target.ifPresent(found -> blocker.ifPresentOrElse(
                actor -> lockPair(actor, found),
                () -> followRows.lock(blockLockKey(actorUri, found.uri().toString()))));
        if (activityUri != null) {
            followRows.lock(activityUri);
            blocks.markUndone(activityUri, actorUri, undoAt);
        }
        var stored = activityUri == null ? Optional.<BlockRepository.Row>empty()
                : blocker.flatMap(actor -> blocks.findByActivity(actor.id(), activityUri));
        var arrival = firstArrival.or(() -> stored.map(BlockRepository.Row::activityAt));
        var targetId = target.map(Actor::id).or(() -> stored.map(BlockRepository.Row::targetId));
        if (targetId.isPresent() && (arrival.isEmpty() || !arrival.get().isAfter(undoAt))) {
            var upTo = arrival.orElse(undoAt);
            blocks.markPairUndone(actorUri, targetId.get(), upTo);
            blocker.ifPresent(actor -> blocks.deleteByPair(actor.id(), targetId.get(), upTo));
        } else if (activityUri != null) {
            blocker.ifPresent(actor -> blocks.deleteByActivity(actor.id(), activityUri));
        }
    }

    /**
     * Removes the blocks an actor made and those of it.
     */
    public void removeForActor(UUID actorId) {
        blocks.deleteForActor(actorId);
    }

    /**
     * Removes the blocks that a domain's remote actors made of local accounts, in batches that commit by themselves. Local
     * accounts' blocks of those actors are kept, since a domain block can be lifted.
     *
     * @param domain a domain from {@link ActorService#remoteDomains}
     */
    public void removeForDomain(String domain) {
        var after = new UUID(0, 0);
        List<UUID> actorIds;
        do {
            actorIds = followRows.findRemoteActorIds(domain, after, REMOVAL_BATCH_SIZE);
            if (!actorIds.isEmpty()) {
                blocks.deleteMadeBy(actorIds);
                after = actorIds.getLast();
            }
        } while (actorIds.size() == REMOVAL_BATCH_SIZE);
    }

    /**
     * Locks a pair of accounts for a block in either direction, then the follows each way, so that blocks and follows of the
     * same two accounts are made one at a time. Each lock is taken in an order that doesn't depend on who's blocking, so two
     * accounts blocking each other at once can't deadlock.
     */
    private void lockPair(Actor one, Actor other) {
        followRows.lock(blockLockKey(one.uri().toString(), other.uri().toString()));
        var oneWay = FollowService.pairKey(one.uri().toString(), other.id());
        var otherWay = FollowService.pairKey(other.uri().toString(), one.id());
        followRows.lock(oneWay.compareTo(otherWay) < 0 ? oneWay : otherWay);
        followRows.lock(oneWay.compareTo(otherWay) < 0 ? otherWay : oneWay);
    }

    private static String blockLockKey(String oneUri, String otherUri) {
        return oneUri.compareTo(otherUri) < 0 ? "blocks\n" + oneUri + "\n" + otherUri : "blocks\n" + otherUri + "\n" + oneUri;
    }
}
