package dev.biribiri.elysium.moderation;

import dev.biribiri.elysium.actor.IdPage;
import dev.biribiri.elysium.actor.Ids;
import dev.biribiri.elysium.moderation.internal.EmailDomainBlockRepository;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * The email providers admins have blocked, as with Mastodon's email domain blocks. {@link EmailBlocks} decides which
 * addresses they apply to.
 */
@Service
public class EmailDomainBlocks {

    private final EmailDomainBlockRepository blocks;

    EmailDomainBlocks(EmailDomainBlockRepository blocks) {
        this.blocks = blocks;
    }

    /**
     * @throws InvalidDomainBlockException if it isn't a domain that can be blocked
     * @throws InvalidEmailBlockException  if it's already blocked
     */
    public EmailDomainBlock create(@Nullable String domain, boolean allowWithApproval) {
        // PostgreSQL keeps microseconds, and this has to look the same once it's read back.
        var now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        var block = new EmailDomainBlock(Ids.timeOrdered(now), DomainName.parse(domain), allowWithApproval, now);
        if (!blocks.insert(block)) {
            throw new InvalidEmailBlockException("There's already a block on %s.".formatted(block.domain()));
        }
        return block;
    }

    /**
     * @return whether there was a block with this ID
     */
    public boolean delete(UUID id) {
        return blocks.delete(id);
    }

    public Optional<EmailDomainBlock> find(UUID id) {
        return blocks.find(id);
    }

    public List<EmailDomainBlock> list(IdPage page) {
        return blocks.findPage(page);
    }
}
