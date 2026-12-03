package dev.biribiri.elysium.federation.http;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.util.List;

/**
 * @param allowedPrivateNetworks networks in CIDR form that requests to other servers may reach, even though their
 *                               addresses aren't public. This is for servers on a private network, such as the federation
 *                               test lab, and everything else about a request stays the same.
 * @param sendBlocks             whether a local account's block of a remote actor is sent to the actor as a {@code Block}.
 *                               Without it, the actor's server can tell only that the follows between them ended.
 * @param authorizedFetch        whether fetches of local users' documents need a valid signature, as with Mastodon's
 *                               {@code AUTHORIZED_FETCH}. Without it, a blocked server or suspended actor can still read
 *                               whatever an anonymous request can.
 * @param mlDsaProofs            whether activities get an {@code mldsa44-jcs-2024} integrity proof as well as the
 *                               {@code eddsa-jcs-2022} one. It's off by default, because Fedify requires every proof on an
 *                               activity to verify and only knows {@code eddsa-jcs-2022}, so it would stop accepting the
 *                               activities that reach it through other servers.
 */
@ConfigurationProperties("elysium.federation")
public record FederationProperties(
        @DefaultValue List<String> allowedPrivateNetworks,
        @DefaultValue("true") boolean sendBlocks,
        @DefaultValue("false") boolean authorizedFetch,
        @DefaultValue("false") boolean mlDsaProofs) {
}
