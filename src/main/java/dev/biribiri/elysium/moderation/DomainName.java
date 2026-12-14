package dev.biribiri.elysium.moderation;

import dev.biribiri.elysium.actor.InstanceProperties;
import org.jspecify.annotations.Nullable;

import java.net.IDN;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Puts domains in the one form that blocks are stored and compared in: lowercase ASCII, with no port or trailing dot. This
 * doesn't use {@code HostHeader}, which defines the {@code Host} header that signatures cover, and keeps the port.
 *
 * <p>Other modules use this for any other list of domains that covers their subdomains, so that they all read domains and
 * match hosts the same way that blocks do.
 */
public final class DomainName {

    private static final int MAX_LENGTH = 253;

    private static final String NOT_A_DOMAIN = "Enter only a domain, like example.com, with no wildcard, port, or URL parts.";

    /**
     * The most labels a name can have within {@value MAX_LENGTH} characters. A longer host can't exist, but it's still
     * compared by its last labels, so that padding one with more subdomains can't get it past a block.
     */
    private static final int MAX_SUFFIXES = 127;

    private static final Pattern LABEL = Pattern.compile("[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?");

    /**
     * Browsers treat a host as an IP address if its last label is a number, in decimal or hexadecimal.
     */
    private static final Pattern NUMERIC_LABEL = Pattern.compile("[0-9]+|0x[0-9a-f]*");

    private DomainName() {
    }

    /**
     * Reads a domain that an admin entered, such as one to block or allow. The exception's messages can be shown to them.
     *
     * @return the domain in the form that's stored
     * @throws InvalidDomainBlockException if it isn't a domain that can be blocked or allowed
     */
    public static String parse(@Nullable String value) {
        if (value == null || value.isBlank()) {
            throw new InvalidDomainBlockException("Enter a domain.");
        }
        var name = withoutTrailingDot(value.strip());
        String ascii;
        try {
            ascii = IDN.toASCII(name, IDN.USE_STD3_ASCII_RULES).toLowerCase(Locale.ROOT);
        } catch (IllegalArgumentException e) {
            throw new InvalidDomainBlockException(NOT_A_DOMAIN);
        }
        if (!stillTheSameName(name, ascii)) {
            throw new InvalidDomainBlockException(
                    "That domain can be read in more than one way. Enter its xn-- form instead.");
        }
        if (ascii.length() > MAX_LENGTH) {
            throw new InvalidDomainBlockException("That domain is too long.");
        }
        var labels = ascii.split("\\.", -1);
        for (var label : labels) {
            if (!LABEL.matcher(label).matches()) {
                throw new InvalidDomainBlockException(NOT_A_DOMAIN);
            }
        }
        if (NUMERIC_LABEL.matcher(labels[labels.length - 1]).matches()) {
            throw new InvalidDomainBlockException("Enter a domain, not an IP address.");
        }
        if (labels.length < 2) {
            throw new InvalidDomainBlockException("A whole top-level domain can't be used.");
        }
        return ascii;
    }

    /**
     * {@link IDN} follows IDNA2003, which replaces some characters rather than encoding them, such as ß with ss. That would
     * block an unrelated server and leave the intended one alone.
     */
    private static boolean stillTheSameName(String name, String ascii) {
        return name.chars().allMatch(character -> character < 128)
                || Normalizer.normalize(name.toLowerCase(Locale.ROOT), Normalizer.Form.NFC).equals(IDN.toUnicode(ascii));
    }

    /**
     * Reads a host from another server, with or without a port. This comes from outside, so it never fails.
     *
     * @return the host in the form that's stored, or empty if a block can't apply to it, such as for an IP address
     */
    public static Optional<String> normalizeHost(@Nullable String host) {
        if (host == null || host.isEmpty() || host.startsWith("[")) {
            return Optional.empty();
        }
        var name = withoutTrailingDot(withoutPort(host));
        String ascii;
        try {
            ascii = IDN.toASCII(name).toLowerCase(Locale.ROOT);
        } catch (IllegalArgumentException e) {
            // Too long for IDN, which doesn't matter, because only its last labels are compared. Other servers can't send
            // anything here that isn't ASCII, because URI.getHost returns null for it.
            ascii = name.toLowerCase(Locale.ROOT);
        }
        var last = ascii.substring(ascii.lastIndexOf('.') + 1);
        return last.isEmpty() || NUMERIC_LABEL.matcher(last).matches() ? Optional.empty() : Optional.of(ascii);
    }

    /**
     * Whether a host is this server's, or the domain in its accounts' addresses, whatever the port.
     */
    static boolean isOwn(String host, InstanceProperties instance) {
        var name = normalizeHost(host);
        return name.isPresent() && (name.equals(normalizeHost(instance.baseUrl().getHost()))
                || name.equals(normalizeHost(instance.accountDomain())));
    }

    /**
     * @param domain a domain in the form that's stored
     * @return the domain and each domain above it that a block could be on, which leaves out the top level
     */
    public static List<String> suffixes(String domain) {
        var suffixes = new ArrayList<String>();
        // Starts from the top level, so that the cap can only leave out the longest ones.
        var dot = domain.lastIndexOf('.');
        while (dot > 0 && suffixes.size() < MAX_SUFFIXES) {
            dot = domain.lastIndexOf('.', dot - 1);
            suffixes.add(domain.substring(dot + 1));
        }
        return suffixes;
    }

    private static String withoutPort(String host) {
        var colon = host.lastIndexOf(':');
        return colon == -1 ? host : host.substring(0, colon);
    }

    private static String withoutTrailingDot(String name) {
        return name.endsWith(".") ? name.substring(0, name.length() - 1) : name;
    }
}
