package dev.biribiri.elysium.actor;

/**
 * The public keys that check a local actor's integrity proofs, one for each cryptosuite, in SubjectPublicKeyInfo PEM form.
 *
 * @param ed25519Pem checks {@code eddsa-jcs-2022} proofs
 * @param mlDsa44Pem checks {@code mldsa44-jcs-2024} proofs
 */
public record ProofPublicKeys(String ed25519Pem, String mlDsa44Pem) {
}
