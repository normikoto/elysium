package dev.biribiri.elysium.federation.web;

import dev.biribiri.elysium.federation.http.FederationProperties;
import dev.biribiri.elysium.moderation.DomainAllows;
import org.springframework.stereotype.Component;

/**
 * Whether fetches of local users' documents need a valid signature right now. Allowlist mode turns it on, as Mastodon's
 * limited federation mode does, since otherwise a server that isn't allowed could still read whatever an anonymous request
 * can. That mode can change at any time, so this is asked on each request.
 */
@Component
class AuthorizedFetch {

    private final FederationProperties federation;
    private final DomainAllows allows;

    AuthorizedFetch(FederationProperties federation, DomainAllows allows) {
        this.federation = federation;
        this.allows = allows;
    }

    boolean required() {
        return federation.authorizedFetch() || allows.enabled();
    }
}
