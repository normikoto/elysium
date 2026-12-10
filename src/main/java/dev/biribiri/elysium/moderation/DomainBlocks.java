package dev.biribiri.elysium.moderation;

import dev.biribiri.elysium.actor.Actor;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.actor.IdPage;
import dev.biribiri.elysium.actor.Ids;
import dev.biribiri.elysium.actor.InstanceProperties;
import dev.biribiri.elysium.moderation.internal.DomainAllowRepository;
import dev.biribiri.elysium.moderation.internal.DomainBlockRepository;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.time.Instant;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The servers this one has cut off or limited. A block is a suspension, which cuts a server off, a {@code silence}, which
 * limits it by hiding its actors from whoever doesn't follow them, or a {@code noop}, which only does what its other
 * settings say, such as rejecting its attachments. Each check goes to the database rather than a cache, so that a block
 * applies straight away on every node. This is one indexed lookup, and requests that it's checked for already do far more
 * work.
 *
 * <p>While allowlist mode is on, a server that no {@link DomainAllows allow} covers counts as suspended, so every check
 * here that says "blocked" or "suspended" includes it.
 *
 * <p>Whether an actor is limited is read in SQL through {@link dev.biribiri.elysium.actor.ActorSql#limited}, which also
 * counts an admin's limit on the account.
 */
@Service
public class DomainBlocks {

    public static final int MAX_COMMENT_LENGTH = 1000;

    private final DomainBlockRepository blocks;
    private final DomainAllowRepository allows;
    private final InstanceProperties instance;
    private final ApplicationEventPublisher events;
    private final ActorService actors;

    DomainBlocks(DomainBlockRepository blocks, DomainAllowRepository allows, InstanceProperties instance,
                 ApplicationEventPublisher events, ActorService actors) {
        this.blocks = blocks;
        this.allows = allows;
        this.instance = instance;
        this.events = events;
        this.actors = actors;
    }

    /**
     * @param domain  the domain to block, along with its subdomains
     * @param comment a note for admins, or null or empty for none
     * @throws InvalidDomainBlockException  if this domain can't be blocked
     * @throws DomainBlockConflictException if it's already blocked
     */
    @Transactional
    public DomainBlock create(@Nullable String domain, @Nullable String comment) {
        return create(domain, DomainBlock.Severity.SUSPEND, false, comment);
    }

    /**
     * @param domain      the domain to block, along with its subdomains
     * @param rejectMedia whether to reject its attachments, which a suspension does anyway
     * @param comment     a note for admins, or null or empty for none
     * @throws InvalidDomainBlockException  if this domain can't be blocked
     * @throws DomainBlockConflictException if it's already blocked, or a broader block does as much
     */
    @Transactional
    public DomainBlock create(@Nullable String domain, DomainBlock.Severity severity, boolean rejectMedia,
                              @Nullable String comment) {
        var name = DomainName.parse(domain);
        // Empty for an IP address, which parse has already refused to block.
        var ownHost = DomainName.normalizeHost(instance.baseUrl().getHost());
        if (ownHost.isPresent() && (ownHost.get().equals(name) || ownHost.get().endsWith("." + name))) {
            throw new InvalidDomainBlockException("This server can't block itself.");
        }
        var now = Instant.now();
        var block = new DomainBlock(Ids.timeOrdered(now), name, cleanComment(comment), now, severity, rejectMedia);
        // As on Mastodon, a subdomain can have a block that does more than a broader one, such as suspending it.
        var conflict = blocks.findCovering(DomainName.suffixes(name)).stream()
                .filter(existing -> existing.domain().equals(name) || !block.stricterThan(existing))
                .findFirst();
        if (conflict.isPresent()) {
            throw new DomainBlockConflictException(conflict.get());
        }
        if (!blocks.insert(block)) {
            // Another request got there since the check above, and has committed by now.
            throw new DomainBlockConflictException(blocks.findCovering(List.of(name)).stream().findFirst().orElse(block));
        }
        if (severity == DomainBlock.Severity.SUSPEND) {
            events.publishEvent(new DomainBlocked(block.id()));
        } else if (rejectMedia) {
            events.publishEvent(new DomainMediaRejected(block.id()));
        }
        return block;
    }

    /**
     * Changes what a block does. Making it a suspension removes what's stored from the server, as a new one does, and
     * rejecting its media removes the copies of its attachments. Neither comes back if that's undone.
     *
     * @param comment a note for admins, or null or empty for none
     * @return the block, if there is one with this ID
     */
    @Transactional
    public Optional<DomainBlock> update(UUID id, DomainBlock.Severity severity, boolean rejectMedia,
                                         @Nullable String comment) {
        var cleaned = cleanComment(comment);
        return blocks.findAndLock(id).flatMap(old -> blocks.update(id, severity, rejectMedia, cleaned).map(updated -> {
            if (old.severity() != DomainBlock.Severity.SUSPEND && updated.severity() == DomainBlock.Severity.SUSPEND) {
                events.publishEvent(new DomainBlocked(id));
            } else if (!old.rejectsMedia() && updated.rejectsMedia()) {
                events.publishEvent(new DomainMediaRejected(id));
            }
            if (old.rejectsMedia() && !updated.rejectsMedia()) {
                events.publishEvent(new DomainMediaAllowed(updated.domain()));
            }
            return updated;
        }));
    }

    /**
     * @param comment a note for admins, or null or empty for none
     * @return the block, if there is one with this ID
     */
    public Optional<DomainBlock> updateComment(UUID id, @Nullable String comment) {
        return blocks.updateComment(id, cleanComment(comment));
    }

    /**
     * Stops blocking a domain. Nothing that was removed comes back, but its server can start again, such as by asking to
     * follow again.
     *
     * @return whether there was a block with this ID
     */
    @Transactional
    public boolean delete(UUID id) {
        var deleted = blocks.deleteReturning(id);
        deleted.filter(DomainBlock::rejectsMedia)
                .ifPresent(block -> events.publishEvent(new DomainMediaAllowed(block.domain())));
        return deleted.isPresent();
    }

    public Optional<DomainBlock> find(UUID id) {
        return blocks.find(id);
    }

    public List<DomainBlock> list(IdPage page) {
        return blocks.findPage(page);
    }

    /**
     * @return the blocks that suspend or limit a server, in order of their domains, which are the ones that can be
     *         published
     */
    public List<DomainBlock> suspendedOrLimited() {
        return blocks.findSuspendedOrLimited();
    }

    /**
     * @param host a host from another server, with or without a port. A host that can't be read isn't blocked, so callers
     *             still have to deal with it the way they would anyway.
     * @return whether this host is covered by a suspension, or isn't allowed while allowlist mode is on. A block that
     *         limits a server, or only rejects its media, doesn't count. For an actor, {@link #isBlocked(Actor)} and {@link #isActorBlocked} also cover its address's
     *         domain.
     */
    public boolean isBlocked(@Nullable String host) {
        return host != null && !blockedHosts(Collections.singleton(host)).isEmpty();
    }

    /**
     * Like {@link #isBlocked(String)}, counting only suspensions and not allowlist mode, for a fetch that isn't from a
     * server as such, such as of a file or a web page.
     */
    public boolean isSuspended(@Nullable String host) {
        return host != null && !covered(Collections.singleton(host), blocks::findBlocked).isEmpty();
    }

    /**
     * Whether a suspension covers an actor's server or the domain of its verified address, as Mastodon's blocks cover the
     * domain in an account's address. A local actor never is.
     */
    public boolean isBlocked(Actor actor) {
        return !blockedHosts(domainsOf(actor)).isEmpty();
    }

    /**
     * Like {@link #isBlocked(Actor)}, for an actor known by its URI: its host is checked, and if it's stored, its address's
     * domain. Its server can't escape a block on the address's domain, because everything that would change the stored
     * address checks this first.
     */
    public boolean isActorBlocked(URI actorUri) {
        return isBlocked(actorUri.getHost()) || actors.findByUri(actorUri)
                .map(Actor::addressDomain)
                .filter(this::isBlocked)
                .isPresent();
    }

    /**
     * @return whether an actor's attachments are rejected by a block on its server or on its address's domain, whether
     *         the block rejects them or suspends. An admin's rejection of the actor's own isn't counted.
     */
    public boolean rejectsMedia(Actor actor) {
        var domains = domainsOf(actor);
        return !covered(domains, blocks::findMediaRejected).isEmpty() || !notAllowed(domains).isEmpty();
    }

    /**
     * Like {@link #isBlocked(Actor)}, with a single query for all of them.
     *
     * @return the IDs of those that are covered by a suspension
     */
    public Set<UUID> blockedAmong(Collection<Actor> actors) {
        var blocked = blockedHosts(actors.stream().flatMap(actor -> domainsOf(actor).stream()).toList());
        return actors.stream()
                .filter(actor -> domainsOf(actor).stream().anyMatch(blocked::contains))
                .map(Actor::id)
                .collect(Collectors.toSet());
    }

    /**
     * The actor's URI's host, as federation has always checked, its domain, as SQL checks, and its address's domain.
     */
    private static List<String> domainsOf(Actor actor) {
        return Stream.of(actor.uri().getHost(), actor.domain(), actor.addressDomain())
                .filter(Objects::nonNull)
                .distinct()
                .toList();
    }

    /**
     * @param host as for {@link #isBlocked}
     * @return whether this host's attachments are rejected, by a block that rejects them, by a suspension, or by
     *         allowlist mode
     */
    public boolean rejectsMedia(@Nullable String host) {
        if (host == null) {
            return false;
        }
        var hosts = Collections.singleton(host);
        return !covered(hosts, blocks::findMediaRejected).isEmpty() || !notAllowed(hosts).isEmpty();
    }

    /**
     * Like {@link #isBlocked}, with a single query for all of them.
     *
     * @return those hosts that are covered by a block, each as it was given here
     */
    public Set<String> blockedHosts(Collection<String> hosts) {
        var suspended = covered(hosts, blocks::findBlocked);
        var notAllowed = notAllowed(hosts);
        if (notAllowed.isEmpty()) {
            return suspended;
        }
        var blocked = new HashSet<>(suspended);
        blocked.addAll(notAllowed);
        return blocked;
    }

    /**
     * @return those of these hosts that allowlist mode cuts off, which is none while it's off. A host that can't be read,
     *         such as an IP address, can't be allowed, so it's cut off. This server's own hosts never are.
     */
    private Set<String> notAllowed(Collection<String> hosts) {
        if (hosts.isEmpty() || !allows.modeEnabled()) {
            return Set.of();
        }
        var allowed = covered(hosts, allows::findAllowed);
        return hosts.stream()
                .filter(host -> !allowed.contains(host) && !isOwn(host))
                .collect(Collectors.toSet());
    }

    private boolean isOwn(String host) {
        var name = DomainName.normalizeHost(host);
        return name.isPresent() && (name.equals(DomainName.normalizeHost(instance.baseUrl().getHost()))
                || name.equals(DomainName.normalizeHost(instance.accountDomain())));
    }

    private static Set<String> covered(Collection<String> hosts, Function<Set<String>, Set<String>> find) {
        var suffixes = new HashMap<String, List<String>>();
        for (var host : hosts) {
            DomainName.normalizeHost(host).ifPresent(name -> suffixes.put(host, DomainName.suffixes(name)));
        }
        var all = suffixes.values().stream().flatMap(List::stream).collect(Collectors.toSet());
        if (all.isEmpty()) {
            return Set.of();
        }
        var blocked = find.apply(all);
        return suffixes.entrySet().stream()
                .filter(entry -> entry.getValue().stream().anyMatch(blocked::contains))
                .map(Map.Entry::getKey)
                .collect(Collectors.toSet());
    }

    private static @Nullable String cleanComment(@Nullable String comment) {
        if (comment == null || comment.isBlank()) {
            return null;
        }
        if (comment.length() > MAX_COMMENT_LENGTH) {
            throw new InvalidDomainBlockException(
                    "Comments can't be longer than %d characters.".formatted(MAX_COMMENT_LENGTH));
        }
        if (!Comments.isStorable(comment)) {
            throw new InvalidDomainBlockException("Comments can't contain invalid characters.");
        }
        return comment.strip();
    }
}
