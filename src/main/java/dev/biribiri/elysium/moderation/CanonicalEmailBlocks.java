package dev.biribiri.elysium.moderation;

import dev.biribiri.elysium.actor.IdPage;
import dev.biribiri.elysium.actor.Ids;
import dev.biribiri.elysium.moderation.internal.CanonicalEmailBlockRepository;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * The email addresses that can't be used, as with Mastodon's canonical email blocks: those that admins have blocked, and
 * those of suspended accounts. {@link EmailBlocks} applies them.
 */
@Service
public class CanonicalEmailBlocks {

    private static final Pattern HASH = Pattern.compile("[0-9a-f]{64}");

    private final CanonicalEmailBlockRepository blocks;

    CanonicalEmailBlocks(CanonicalEmailBlockRepository blocks) {
        this.blocks = blocks;
    }

    /**
     * @throws InvalidEmailBlockException if it isn't an address, or is already blocked
     */
    public CanonicalEmailBlock create(@Nullable String email) {
        return insert(hash(email), null).orElseThrow(CanonicalEmailBlocks::taken);
    }

    /**
     * Blocks the address with this hash, such as one from another server's block.
     *
     * @throws InvalidEmailBlockException if it isn't a SHA-256 hash, or is already blocked
     */
    public CanonicalEmailBlock createFromHash(String emailHash) {
        var hash = emailHash.strip().toLowerCase(Locale.ROOT);
        if (!HASH.matcher(hash).matches()) {
            throw new InvalidEmailBlockException("Enter a SHA-256 hash, as 64 hexadecimal digits.");
        }
        return insert(hash, null).orElseThrow(CanonicalEmailBlocks::taken);
    }

    /**
     * Blocks a suspended account's address until {@link #removeForUnsuspended}. An address that's already blocked keeps
     * the block it has.
     */
    public void createForSuspended(UUID accountId, String email) {
        CanonicalEmail.hash(email).ifPresent(hash -> insert(hash, accountId));
    }

    /**
     * Removes the blocks that suspending an account made. One that also covers the address of another suspended account
     * becomes that account's, since each address has only one block, which the first of them to be suspended got.
     *
     * @param stillSuspended the addresses of the other suspended accounts
     */
    public void removeForUnsuspended(UUID accountId, Map<UUID, String> stillSuspended) {
        var removed = blocks.deleteByAccount(accountId);
        if (removed.isEmpty()) {
            return;
        }
        // Only for the hashes removed here, so that this doesn't restore a block an admin has removed.
        stillSuspended.forEach((other, email) ->
                CanonicalEmail.hash(email).filter(removed::contains).ifPresent(hash -> insert(hash, other)));
    }

    /**
     * Keeps the block on a suspended account's address once the account is deleted, even if another suspended account with
     * a variant of the address has the block, and its suspension ends. A block an admin has removed isn't restored.
     */
    public void keepForDeleted(String email) {
        CanonicalEmail.hash(email).ifPresent(blocks::forgetAccountOf);
    }

    /**
     * Keeps a deleted account's block, since deleting it mustn't let the person back in, but not whose it was.
     */
    void forgetAccount(UUID accountId) {
        blocks.forgetAccount(accountId);
    }

    /**
     * @return the block on an address or its variants, if there is one
     * @throws InvalidEmailBlockException if it isn't an address
     */
    public Optional<CanonicalEmailBlock> matching(@Nullable String email) {
        return blocks.findByHash(hash(email));
    }

    /**
     * @return whether there was a block with this ID
     */
    public boolean delete(UUID id) {
        return blocks.delete(id);
    }

    public Optional<CanonicalEmailBlock> find(UUID id) {
        return blocks.find(id);
    }

    public List<CanonicalEmailBlock> list(IdPage page) {
        return blocks.findPage(page);
    }

    private Optional<CanonicalEmailBlock> insert(String hash, @Nullable UUID accountId) {
        // PostgreSQL keeps microseconds, and this has to look the same once it's read back.
        var now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        var block = new CanonicalEmailBlock(Ids.timeOrdered(now), hash, accountId, now);
        return blocks.insert(block) ? Optional.of(block) : Optional.empty();
    }

    private static String hash(@Nullable String email) {
        return CanonicalEmail.hash(email).orElseThrow(() -> new InvalidEmailBlockException("Enter an email address."));
    }

    private static InvalidEmailBlockException taken() {
        return new InvalidEmailBlockException("That address is already blocked.");
    }
}
