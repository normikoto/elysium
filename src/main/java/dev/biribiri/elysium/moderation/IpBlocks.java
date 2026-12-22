package dev.biribiri.elysium.moderation;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Ticker;
import dev.biribiri.elysium.actor.IdPage;
import dev.biribiri.elysium.actor.Ids;
import dev.biribiri.elysium.moderation.IpBlock.Severity;
import dev.biribiri.elysium.moderation.internal.IpBlockRepository;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.net.InetAddress;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The addresses admins have blocked, as with Mastodon's IP blocks. This decides which block applies to an address, and the
 * {@code auth} module enforces it.
 *
 * <p>Every request asks, so the blocks are kept in memory. A change here shows at once, and one made by another copy of the
 * server, or by a command, within {@link #MAX_AGE}.
 */
@Service
public class IpBlocks {

    public static final int MAX_COMMENT_LENGTH = 1000;

    static final Duration MAX_AGE = Duration.ofMinutes(1);

    private static final Logger log = LoggerFactory.getLogger(IpBlocks.class);

    private final IpBlockRepository blocks;
    private final Clock clock;
    /** Only ever has one entry. */
    private final Cache<Boolean, Loaded> cache;
    private volatile Loaded last = new Loaded(List.of());

    @Autowired
    IpBlocks(IpBlockRepository blocks) {
        this(blocks, Clock.systemUTC(), Ticker.systemTicker());
    }

    IpBlocks(IpBlockRepository blocks, Clock clock, Ticker ticker) {
        this.blocks = blocks;
        this.clock = clock;
        this.cache = Caffeine.newBuilder().expireAfterWrite(MAX_AGE).ticker(ticker).build();
    }

    /**
     * Finds what a request's address isn't allowed to do.
     *
     * @param remoteAddress the address, as the servlet container gives it
     * @return the severity of the strictest block that covers it, or empty if none does
     */
    public Optional<Severity> severityFor(String remoteAddress) {
        var now = clock.instant();
        return IpRange.parseAddress(remoteAddress)
                .flatMap(address -> cache.get(true, _ -> load()).covering(address)
                        .filter(block -> block.appliesAt(now))
                        .map(IpBlock::severity)
                        .max(Comparator.naturalOrder()));
    }

    /**
     * @param comment       a note for admins, or null
     * @param expiresAt     when it stops applying, or null for never
     * @param remoteAddress the address of whoever is adding it, which it can't cut off
     * @throws InvalidIpBlockException if it can't be saved, such as when the range already has a block
     */
    @Transactional
    public IpBlock create(
            @Nullable String range,
            Severity severity,
            @Nullable String comment,
            @Nullable Instant expiresAt,
            String remoteAddress) {
        var now = databaseTime(clock.instant());
        var block = new IpBlock(Ids.timeOrdered(now), IpRange.parse(range), severity, clean(comment), now,
                expiresAt == null ? null : databaseTime(expiresAt));
        refuseLockout(block, remoteAddress);
        // An expired block could still have the range.
        blocks.deleteExpired();
        if (!blocks.insert(block)) {
            throw taken(block.range());
        }
        forgetOnCommit();
        return block;
    }

    /**
     * Changes a block. Null keeps what it has, and an empty comment removes it.
     *
     * @param remoteAddress the address of whoever is changing it, which it can't cut off
     * @return the block as changed, or empty if there's none with this ID
     * @throws InvalidIpBlockException if it can't be saved, such as when another block has the range
     */
    @Transactional
    public Optional<IpBlock> update(
            UUID id,
            @Nullable String range,
            @Nullable Severity severity,
            @Nullable String comment,
            @Nullable Expiry expiry,
            String remoteAddress) {
        var found = blocks.findForUpdate(id);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        var old = found.get();
        var expiresAt = expiry == null ? old.expiresAt() : expiry.at();
        var changed = new IpBlock(
                id,
                range == null ? old.range() : IpRange.parse(range),
                severity == null ? old.severity() : severity,
                comment == null ? old.comment() : clean(comment),
                old.createdAt(),
                expiresAt == null ? null : databaseTime(expiresAt));
        refuseLockout(changed, remoteAddress);
        blocks.deleteExpired();
        try {
            blocks.update(changed);
        } catch (DuplicateKeyException _) {
            throw taken(changed.range());
        }
        forgetOnCommit();
        return Optional.of(changed);
    }

    /**
     * @return whether there was a block with this ID
     */
    @Transactional
    public boolean delete(UUID id) {
        forgetOnCommit();
        return blocks.delete(id);
    }

    /**
     * @return whether there was a block on exactly this range
     */
    @Transactional
    public boolean delete(IpRange range) {
        forgetOnCommit();
        return blocks.delete(range);
    }

    public Optional<IpBlock> find(UUID id) {
        return blocks.find(id);
    }

    public List<IpBlock> list(IdPage page) {
        return blocks.findPage(page);
    }

    /**
     * @return every block, newest first
     */
    public List<IpBlock> all() {
        return blocks.findAll();
    }

    /**
     * Removes blocks that no longer apply. They've already stopped working by then.
     */
    void removeExpired() {
        blocks.deleteExpired();
    }

    /**
     * If the blocks can't be read, the last ones that were stay in use, or none if there never were any, since a database
     * that's down shouldn't also refuse everyone. That's kept as long as any other answer, so that requests don't each wait
     * for the database.
     */
    private Loaded load() {
        try {
            last = new Loaded(blocks.findAll());
        } catch (RuntimeException e) {
            log.warn("Couldn't read the IP blocks, so the last known ones stay in use", e);
        }
        return last;
    }

    /**
     * Before the commit, another request could read the old blocks back into the cache. One that's already reading them
     * could still do so after it, and {@link Cache#invalidateAll} would miss that, while {@link Cache#invalidate} waits for
     * the read to end.
     */
    private void forgetOnCommit() {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            cache.invalidate(true);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                cache.invalidate(true);
            }
        });
    }

    /**
     * Whoever cut themselves off couldn't undo it without a command. Behind a proxy that doesn't pass on its clients'
     * addresses, theirs is the proxy's, and blocking that would cut everyone off.
     */
    private static void refuseLockout(IpBlock block, String remoteAddress) {
        if (block.severity() == Severity.NO_ACCESS
                && IpRange.parseAddress(remoteAddress).filter(block.range()::covers).isPresent()) {
            throw new InvalidIpBlockException(
                    "That includes your own address, %s, so you'd lose access to this server.".formatted(remoteAddress));
        }
    }

    private static InvalidIpBlockException taken(IpRange range) {
        return new InvalidIpBlockException("There's already a block on %s.".formatted(range));
    }

    private static String clean(@Nullable String comment) {
        if (comment == null) {
            return "";
        }
        if (comment.length() > MAX_COMMENT_LENGTH) {
            throw new InvalidIpBlockException("Comments can't be longer than %d characters.".formatted(MAX_COMMENT_LENGTH));
        }
        if (!Comments.isStorable(comment)) {
            throw new InvalidIpBlockException("Comments can't contain invalid characters.");
        }
        return comment.strip();
    }

    /**
     * What PostgreSQL keeps of it, so that a block looks the same when it's saved and when it's read back.
     */
    private static Instant databaseTime(Instant instant) {
        return instant.truncatedTo(ChronoUnit.MICROS);
    }

    /**
     * A change to when a block expires.
     *
     * @param at when, or null for never
     */
    public record Expiry(@Nullable Instant at) {
    }

    /**
     * Blocks by their range. An address is only in one range of each length, so finding its blocks takes a lookup for each
     * length in use, however many blocks there are.
     */
    private static final class Loaded {

        private final Map<IpRange, IpBlock> byRange;
        private final List<Length> lengths;

        Loaded(List<IpBlock> blocks) {
            this.byRange = blocks.stream().collect(Collectors.toMap(IpBlock::range, Function.identity()));
            this.lengths = byRange.keySet().stream()
                    .map(range -> new Length(IpRange.bits(range.network()), range.prefix()))
                    .distinct()
                    .toList();
        }

        Stream<IpBlock> covering(InetAddress address) {
            return lengths.stream()
                    .filter(length -> length.bits() == IpRange.bits(address))
                    .map(length -> byRange.get(IpRange.of(address, length.prefix())))
                    .filter(Objects::nonNull);
        }

        private record Length(int bits, int prefix) {
        }
    }
}
