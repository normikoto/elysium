package dev.biribiri.elysium.federation.vocab;

import java.net.URI;

/**
 * An actor's {@code publicKey}, which other servers check its signatures with.
 *
 * @param id the key's ID, which signatures name as their {@code keyId}
 */
public record PublicKey(String id, URI owner, String publicKeyPem) {
}
