package dev.biribiri.elysium.graph;

import dev.biribiri.elysium.graph.internal.FollowSeveranceRepository;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * What local accounts lost when a block or a suspension ended their follows, each announced once with a
 * {@link FollowsSevered}.
 */
@Service
public class FollowSeverances {

    private final FollowSeveranceRepository severances;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate transaction;

    FollowSeverances(FollowSeveranceRepository severances, ApplicationEventPublisher events,
                     PlatformTransactionManager transactionManager) {
        this.severances = severances;
        this.events = events;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    public Optional<FollowSeverance> find(UUID id) {
        return Optional.ofNullable(findAll(List.of(id)).get(id));
    }

    /**
     * @return those that exist, by their IDs
     */
    public Map<UUID, FollowSeverance> findAll(Collection<UUID> ids) {
        return severances.findAll(ids).stream().collect(Collectors.toMap(FollowSeverance::id, Function.identity()));
    }

    /**
     * Removes all follows to and from some remote actors, and records what each local account lost, to be told of it by
     * {@link #announce}.
     */
    void sever(Collection<UUID> remoteActorIds, FollowSeverance.Cause cause, String targetName) {
        severances.sever(remoteActorIds, cause, targetName);
    }

    /**
     * @param domain a domain from {@link dev.biribiri.elysium.actor.ActorService#remoteDomains}
     * @return the domain of the block that suspends it, or empty if only allowlist mode cuts it off
     */
    Optional<String> blockCovering(String domain) {
        return severances.findBlockCovering(domain);
    }

    /**
     * Announces what's been recorded for a cause and not announced yet, including by a run that failed before it got to
     * this. Each one commits by itself, so that a block that many accounts lost follows to doesn't hold one long
     * transaction.
     */
    void announce(FollowSeverance.Cause cause) {
        for (var waiting : severances.findWaiting(cause)) {
            transaction.executeWithoutResult(status -> {
                if (severances.markAnnounced(waiting.id())) {
                    events.publishEvent(new FollowsSevered(waiting.id(), waiting.accountId()));
                }
            });
        }
    }

    /**
     * Records and announces the followers an account lost by blocking a server, as part of the caller's transaction.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    void blockedServer(UUID accountId, String domain, int followers) {
        var id = severances.insertAnnounced(accountId, FollowSeverance.Cause.USER_DOMAIN_BLOCK, domain, followers);
        events.publishEvent(new FollowsSevered(id, accountId));
    }

    void removeForAccount(UUID accountId) {
        severances.deleteForAccount(accountId);
    }
}
