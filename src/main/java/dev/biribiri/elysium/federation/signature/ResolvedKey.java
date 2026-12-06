package dev.biribiri.elysium.federation.signature;

import java.net.URI;
import java.security.PublicKey;

/**
 * A public key, and the actor it's been confirmed to belong to.
 *
 * @param use where the actor's document lists the key, which decides what it can be used for
 */
record ResolvedKey(String keyId, URI owner, PublicKey key, Use use) {

    enum Use {
        /** Listed in {@code publicKey}, so it only checks HTTP signatures. */
        HTTP_SIGNATURES,
        /**
         * Listed in {@code assertionMethod}, as FEP-521a describes. It checks integrity proofs, and HTTP signatures in the
         * algorithm for its type.
         */
        INTEGRITY_PROOFS
    }
}
