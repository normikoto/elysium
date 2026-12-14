package dev.biribiri.elysium.moderation;

import dev.biribiri.elysium.actor.Ids;
import dev.biribiri.elysium.moderation.internal.BubbleDomainRepository;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * The related servers whose public posts the bubble timeline lists, as Akkoma's {@code local_bubble} setting does. This
 * server is always in its own bubble, so it isn't listed. {@link dev.biribiri.elysium.actor.ActorSql#inBubble} decides
 * whose posts they cover.
 *
 * <p>The list is public, since clients read it to decide whether to show the timeline.
 */
@Service
public class BubbleDomains {

    private final BubbleDomainRepository domains;

    BubbleDomains(BubbleDomainRepository domains) {
        this.domains = domains;
    }

    /**
     * Adds a domain to the bubble, without its subdomains. Adding one that's already there changes nothing.
     *
     * @throws InvalidDomainBlockException if it isn't a domain, with a message that can be shown to the admin
     */
    public void add(@Nullable String domain) {
        var name = DomainName.parse(domain);
        var now = Instant.now();
        domains.insert(new BubbleDomain(Ids.timeOrdered(now), name, now));
    }

    /**
     * @return all of them, in alphabetical order
     */
    public List<BubbleDomain> list() {
        return domains.findAll();
    }

    public void delete(UUID id) {
        domains.delete(id);
    }
}
