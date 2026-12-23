package dev.biribiri.elysium.moderation;

import org.jspecify.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Hashes email addresses so that the variants many providers deliver to one mailbox, such as {@code a.lice+2@mail.example}
 * and {@code alice@mail.example}, have the same hash. It's exactly Mastodon's, so that blocks can be copied between servers.
 */
final class CanonicalEmail {

    private static final Pattern ADDRESS = Pattern.compile("([^\\s\\p{Cntrl}@]+)@([^\\s\\p{Cntrl}@]+)");

    private CanonicalEmail() {
    }

    /**
     * @return the SHA-256 hash in lowercase hexadecimal, or empty if it isn't an address at a domain
     */
    static Optional<String> hash(@Nullable String email) {
        if (email == null) {
            return Optional.empty();
        }
        var parts = ADDRESS.matcher(email.strip());
        if (!parts.matches()) {
            return Optional.empty();
        }
        var name = parts.group(1).toLowerCase(Locale.ROOT).replace(".", "");
        var tag = name.indexOf('+');
        var mailbox = tag == -1 ? name : name.substring(0, tag);
        return DomainName.normalizeHost(parts.group(2)).map(domain -> sha256(mailbox + "@" + domain));
    }

    private static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
