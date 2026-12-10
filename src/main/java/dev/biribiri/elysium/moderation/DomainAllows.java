package dev.biribiri.elysium.moderation;

import dev.biribiri.elysium.actor.IdPage;
import dev.biribiri.elysium.actor.Ids;
import dev.biribiri.elysium.moderation.internal.DomainAllowRepository;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * The servers this one federates with while allowlist mode is on, as with Mastodon's limited federation mode, and whether
 * it's on. While it is, every server that no allow covers counts as suspended, which {@link DomainBlocks} and
 * {@link dev.biribiri.elysium.actor.ActorSql} decide. Allows can be listed while it's off, so that the list is ready
 * before turning it on.
 */
@Service
public class DomainAllows {

    private final DomainAllowRepository allows;
    private final ApplicationEventPublisher events;

    DomainAllows(DomainAllowRepository allows, ApplicationEventPublisher events) {
        this.allows = allows;
        this.events = events;
    }

    /**
     * Allows a domain and its subdomains. As on Mastodon, allowing one that's already allowed isn't an error.
     *
     * @return the new allow, or the one the domain already had
     * @throws InvalidDomainAllowException if this domain can't be allowed
     */
    @Transactional
    public DomainAllow create(@Nullable String domain) {
        String name;
        try {
            name = DomainName.parse(domain);
        } catch (InvalidDomainBlockException e) {
            throw new InvalidDomainAllowException(e);
        }
        var now = Instant.now();
        var allow = new DomainAllow(Ids.timeOrdered(now), name, now);
        if (allows.insert(allow)) {
            return allow;
        }
        // Already allowed, perhaps by a request that has committed since this one began.
        return allows.findByDomain(name).orElse(allow);
    }

    public Optional<DomainAllow> find(UUID id) {
        return allows.find(id);
    }

    public List<DomainAllow> list(IdPage page) {
        return allows.findPage(page);
    }

    /**
     * Stops allowing a domain. While allowlist mode is on, what's stored from servers it covered is removed, unless another
     * allow still covers them, and doesn't come back if it's allowed again.
     *
     * @return whether there was an allow with this ID
     */
    @Transactional
    public boolean delete(UUID id) {
        var deleted = allows.deleteReturning(id);
        if (deleted.isPresent() && allows.modeEnabled()) {
            events.publishEvent(new AllowlistNarrowed(deleted.get().domain()));
        }
        return deleted.isPresent();
    }

    /**
     * @return whether allowlist mode is on
     */
    public boolean enabled() {
        return allows.modeEnabled();
    }

    /**
     * Turns allowlist mode on or off. Turning it on cuts off every server that isn't allowed, and removes what's stored from
     * them, as a suspension does. Turning it off again doesn't bring that back.
     */
    @Transactional
    public void setEnabled(boolean enabled) {
        var before = allows.setModeEnabled(enabled);
        if (enabled && !before) {
            events.publishEvent(new AllowlistNarrowed(null));
        }
    }
}
