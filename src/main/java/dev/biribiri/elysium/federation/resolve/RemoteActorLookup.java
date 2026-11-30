package dev.biribiri.elysium.federation.resolve;

import dev.biribiri.elysium.federation.webfinger.WebFingerRequests;
import dev.biribiri.elysium.federation.inbound.RemoteActors;
import dev.biribiri.elysium.federation.signature.ActivityDocuments;
import dev.biribiri.elysium.actor.Actor;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.actor.InstanceProperties;
import dev.biribiri.elysium.actor.RemoteActorResolver;
import dev.biribiri.elysium.moderation.DomainBlocks;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.net.URI;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/**
 * Finds actors on other servers for local accounts, through WebFinger, or by URL for {@link RemoteUrlLookup}. What's found
 * is stored the same way as an actor that sent an activity, and refreshed by {@link RemoteActors}, which checks the document
 * came from the actor's own server. A WebFinger answer only says where to look, so it can't make this server believe anything about an actor that
 * the actor's server doesn't say.
 */
@Component
class RemoteActorLookup implements RemoteActorResolver {

    private static final Logger log = LoggerFactory.getLogger(RemoteActorLookup.class);

    private final ActorService actors;
    private final RemoteActors remoteActors;
    private final WebFingerRequests webFinger;
    private final DomainBlocks blocks;
    private final InstanceProperties instance;
    private final ResolveLimits limits;

    RemoteActorLookup(
            ActorService actors,
            RemoteActors remoteActors,
            WebFingerRequests webFinger,
            DomainBlocks blocks,
            InstanceProperties instance,
            ResolveLimits limits) {
        this.actors = actors;
        this.remoteActors = remoteActors;
        this.webFinger = webFinger;
        this.blocks = blocks;
        this.instance = instance;
        this.limits = limits;
    }

    @Override
    public Optional<Actor> resolveAcct(UUID requester, String username, String domain) {
        return ActivityDocuments.lookUp(() -> lookUpAcct(() -> limits.count(requester), username, domain));
    }

    @Override
    public Optional<Actor> resolveAcctForImport(UUID requester, String username, String domain) {
        return ActivityDocuments.lookUp(() -> lookUpAcct(() -> limits.countImport(requester), username, domain));
    }

    /**
     * @param count counts the lookup toward a limit, which only lookups that make requests do
     */
    private Optional<Actor> lookUpAcct(Runnable count, String username, String domain) {
        var remoteDomain = remoteDomain(username, domain);
        if (remoteDomain.isEmpty()) {
            return Optional.empty();
        }
        var normalized = remoteDomain.get();
        var stored = actors.findRemoteByAcct(username, normalized);
        if (stored.filter(RemoteActors::isFresh).isPresent()) {
            return stored.filter(Actor::isActive);
        }
        count.run();
        var fetched = webFinger(username, normalized)
                .flatMap(answer -> fetch(remoteActors, blocks, answer.actor()));
        var confirmed = fetched.filter(found -> found.isActive() && hasAddress(found, username, normalized));
        if (confirmed.isPresent()) {
            forgetPreviousHolder(stored, confirmed.get(), username, normalized);
            return confirmed;
        }
        // A copy that was just refreshed and no longer has the address mustn't be answered with its older self.
        return stored.filter(copy -> fetched.map(Actor::id).filter(copy.id()::equals).isEmpty())
                .filter(Actor::isActive);
    }

    /**
     * An actor can get an address without advertising it, which leaves the previous holder's copy ranked above it.
     */
    private void forgetPreviousHolder(Optional<Actor> stored, Actor holder, String username, String domain) {
        var address = username + "@" + domain;
        if (stored.filter(copy -> !copy.id().equals(holder.id()) && address.equalsIgnoreCase(copy.webfinger()))
                .isPresent()) {
            actors.forgetWebfinger(address, holder.id());
        }
    }

    @Override
    public Optional<Actor> resolveAcctFresh(UUID requester, String username, String domain, URI alias) {
        return ActivityDocuments.lookUp(() -> lookUpAcctFresh(requester, username, domain, alias));
    }

    private Optional<Actor> lookUpAcctFresh(UUID requester, String username, String domain, URI alias) {
        var remoteDomain = remoteDomain(username, domain);
        if (remoteDomain.isEmpty()) {
            return Optional.empty();
        }
        var normalized = remoteDomain.get();
        limits.count(requester);
        var stored = actors.findRemoteByAcct(username, normalized);
        // A stored actor can be fetched from its URI because its address was checked when it was stored.
        var known = stored.map(Actor::uri)
                .flatMap(uri -> fetchFresh(uri, alias))
                .filter(found -> found.isActive() && hasAddress(found, username, normalized));
        if (known.isPresent()) {
            return known;
        }
        // The address can have moved to another actor since the copy was stored.
        var current = webFinger(username, normalized)
                .map(WebFingerAnswer::actor)
                .filter(uri -> stored.map(Actor::uri).filter(uri::equals).isEmpty())
                .flatMap(uri -> fetchFresh(uri, alias))
                .filter(found -> found.isActive() && hasAddress(found, username, normalized));
        current.ifPresent(found -> forgetPreviousHolder(stored, found, username, normalized));
        return current;
    }

    /**
     * @return the domain, normalized, or empty if the address can't be looked up: it's malformed, this server's, or blocked
     */
    private Optional<String> remoteDomain(String username, String domain) {
        return remoteDomain(username, domain, instance, blocks);
    }

    static Optional<String> remoteDomain(String username, String domain, InstanceProperties instance, DomainBlocks blocks) {
        if (!WebFingerRequests.isAddress(username, domain)) {
            return Optional.empty();
        }
        var normalized = domain.toLowerCase(Locale.ROOT);
        if (instance.isLocalDomain(normalized) || blocks.isBlocked(hostOf(normalized))) {
            return Optional.empty();
        }
        return Optional.of(normalized);
    }

    private Optional<Actor> fetchFresh(URI actorUri, URI alias) {
        try {
            return remoteActors.fetchFresh(actorUri, alias);
        } catch (RuntimeException e) {
            log.debug("Couldn't fetch {}: {}", actorUri, e.getMessage());
            return Optional.empty();
        }
    }

    @Override
    public Optional<Actor> findStored(String username, String domain) {
        return remoteDomain(username, domain)
                .flatMap(normalized -> actors.findRemoteByAcct(username, normalized))
                .filter(Actor::isActive);
    }

    /**
     * Whether an actor that a WebFinger answer pointed to really has the address looked up, since any server can point to
     * any actor. An actor on another domain can still have it, when its server serves WebFinger for a domain that isn't its
     * own, as Mastodon's {@code LOCAL_DOMAIN} does. Then its own server has to give the address as the actor's
     * {@code subject}.
     */
    private boolean hasAddress(Actor actor, String username, String domain) {
        var address = username + "@" + domain;
        if (address.equalsIgnoreCase(actor.webfinger())
                || (actor.domain().equals(domain) && actor.username().equalsIgnoreCase(username))) {
            return true;
        }
        return webFinger(actor.username(), actor.domain())
                .filter(answer -> answer.actor().equals(actor.uri()) && ("acct:" + address).equalsIgnoreCase(answer.subject()))
                .isPresent();
    }

    /**
     * @return the actor's ID, from the first link to an ActivityPub document, and the address the answer gives for it
     */
    private Optional<WebFingerAnswer> webFinger(String username, String domain) {
        return webFinger.lookUp(username, domain).flatMap(RemoteActorLookup::answer);
    }

    private static Optional<WebFingerAnswer> answer(JsonNode descriptor) {
        var subject = descriptor.path("subject").stringValue(null);
        return WebFingerRequests.actorLink(descriptor)
                .map(actor -> new WebFingerAnswer(subject, actor));
    }

    /**
     * @return the stored actor, or empty if it can't be fetched or stored
     */
    static Optional<Actor> fetch(RemoteActors remoteActors, DomainBlocks blocks, URI actorUri) {
        if (blocks.isBlocked(actorUri.getHost())) {
            return Optional.empty();
        }
        try {
            return Optional.of(remoteActors.fetchOrRefresh(actorUri));
        } catch (RuntimeException e) {
            // RemoteActors says why with a PermanentJobFailure or another exception, and either way there's nothing to show.
            log.debug("Couldn't fetch {}: {}", actorUri, e.getMessage());
            return Optional.empty();
        }
    }

    static Optional<URI> parse(@Nullable String value) {
        if (value == null) {
            return Optional.empty();
        }
        try {
            var uri = new URI(value);
            return "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null ? Optional.of(uri) : Optional.empty();
        } catch (java.net.URISyntaxException e) {
            return Optional.empty();
        }
    }

    /**
     * @param subject the address the answer gives, if any
     */
    private record WebFingerAnswer(@Nullable String subject, URI actor) {
    }

    private static String hostOf(String domain) {
        var colon = domain.indexOf(':');
        return colon < 0 ? domain : domain.substring(0, colon);
    }
}
