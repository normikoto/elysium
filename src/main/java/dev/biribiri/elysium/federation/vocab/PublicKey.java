package dev.biribiri.elysium.federation.vocab;

import java.net.URI;

public record PublicKey(String id, URI owner, String publicKeyPem) {
}
