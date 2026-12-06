package dev.biribiri.elysium.federation.signature;

import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.Set;

/**
 * What a signature claims, in a form that doesn't depend on the signature format. Nothing here has been checked against
 * a key yet.
 *
 * @param algorithms    the algorithms the signature may have been made with. Each one only verifies with keys of its own
 *                      type, so the key chooses among them.
 * @param signatureBase the bytes that were signed
 * @param created       when the request was signed. This has to be covered by the signature, because otherwise old
 *                      requests could be sent again with a new time.
 * @param expires       when the signature ends, or null if it doesn't say. This has to be covered by the signature too.
 */
record SignatureClaim(
        String keyId,
        Set<SignatureAlgorithm> algorithms,
        byte[] signatureBase,
        byte[] signature,
        Instant created,
        @Nullable Instant expires
) {

    SignatureClaim {
        algorithms = Set.copyOf(algorithms);
    }
}
