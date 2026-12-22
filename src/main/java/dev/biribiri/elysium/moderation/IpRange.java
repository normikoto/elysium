package dev.biribiri.elysium.moderation;

import org.jspecify.annotations.Nullable;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Optional;
import java.util.StringJoiner;
import java.util.regex.Pattern;

/**
 * An IP address, or a CIDR range of them.
 *
 * @param network the range's first address, with no bits set after the prefix
 * @param prefix  how many of the first bits every address in it shares
 */
public record IpRange(InetAddress network, int prefix) {

    /**
     * {@link InetAddress#ofLiteral} also takes short forms, such as {@code 10.1} for 10.0.0.1, which someone could have
     * meant as something else.
     */
    private static final Pattern IPV4 = Pattern.compile("\\d{1,3}(\\.\\d{1,3}){3}");
    private static final Pattern IPV6 = Pattern.compile("[0-9a-fA-F.]*:[0-9a-fA-F:.]*");
    private static final Pattern PREFIX = Pattern.compile("\\d{1,3}");

    public IpRange {
        if (prefix < 0 || prefix > bits(network) || !network.equals(masked(network, prefix))) {
            throw new IllegalArgumentException("Not a range: " + network.getHostAddress() + "/" + prefix);
        }
    }

    /**
     * Reads an address, which is a range of one, or a range such as {@code 192.0.2.0/24}. Bits after the prefix are
     * cleared, so any address in a range names it.
     *
     * @throws InvalidIpBlockException if it's missing or anything else, such as a hostname
     */
    public static IpRange parse(@Nullable String text) {
        if (text == null || text.isBlank()) {
            throw new InvalidIpBlockException("Enter an IP address or a range.");
        }
        var stripped = text.strip();
        var slash = stripped.indexOf('/');
        var literal = slash < 0 ? stripped : stripped.substring(0, slash);
        var address = literal(literal).orElseThrow(IpRange::invalid);
        if (slash < 0) {
            return new IpRange(address, bits(address));
        }
        var length = stripped.substring(slash + 1);
        // An IPv4 address written as an IPv6 one is read as IPv4, which its prefix wouldn't be counted for.
        if (!PREFIX.matcher(length).matches() || (address instanceof Inet4Address && literal.contains(":"))) {
            throw invalid();
        }
        var prefix = Integer.parseInt(length);
        if (prefix > bits(address)) {
            throw invalid();
        }
        return of(address, prefix);
    }

    /**
     * Reads the address a request came from.
     *
     * @return empty if it isn't one
     */
    static Optional<InetAddress> parseAddress(String remoteAddress) {
        // A link-local address names the interface it was reached on, which isn't part of the address.
        var zone = remoteAddress.indexOf('%');
        return literal(zone < 0 ? remoteAddress : remoteAddress.substring(0, zone));
    }

    /**
     * @return the range with this prefix that the address is in
     */
    static IpRange of(InetAddress address, int prefix) {
        return new IpRange(masked(address, prefix), prefix);
    }

    public boolean covers(InetAddress address) {
        return bits(address) == bits(network) && masked(address, prefix).equals(network);
    }

    /**
     * @return the range in CIDR notation, even for a single address, as Mastodon writes it
     */
    @Override
    public String toString() {
        return (network instanceof Inet4Address ? network.getHostAddress() : shortened(network.getAddress())) + "/" + prefix;
    }

    static int bits(InetAddress address) {
        return address instanceof Inet4Address ? 32 : 128;
    }

    private static InvalidIpBlockException invalid() {
        return new InvalidIpBlockException(
                "Enter an IP address, such as 192.0.2.1, or a range, such as 192.0.2.0/24 or 2001:db8::/64.");
    }

    private static Optional<InetAddress> literal(String text) {
        if (!IPV4.matcher(text).matches() && !IPV6.matcher(text).matches()) {
            return Optional.empty();
        }
        try {
            return Optional.of(InetAddress.ofLiteral(text));
        } catch (IllegalArgumentException _) {
            return Optional.empty();
        }
    }

    private static InetAddress masked(InetAddress address, int prefix) {
        var bytes = address.getAddress();
        for (var i = 0; i < bytes.length; i++) {
            var kept = Math.clamp(prefix - i * 8L, 0, 8);
            bytes[i] = (byte) (bytes[i] & (0xff << (8 - kept)));
        }
        try {
            return InetAddress.getByAddress(bytes);
        } catch (UnknownHostException e) {
            throw new IllegalStateException("The length can't have changed", e);
        }
    }

    /**
     * Writes an IPv6 address as RFC 5952 does, with its longest run of zeros left out, which Java doesn't.
     */
    private static String shortened(byte[] bytes) {
        var groups = new int[8];
        for (var i = 0; i < groups.length; i++) {
            groups[i] = (bytes[2 * i] & 0xff) << 8 | (bytes[2 * i + 1] & 0xff);
        }
        var start = 0;
        var length = 0;
        for (var i = 0; i < groups.length; i++) {
            var end = i;
            while (end < groups.length && groups[end] == 0) {
                end++;
            }
            if (end - i > length) {
                start = i;
                length = end - i;
            }
        }
        // A single zero isn't shortened.
        return length < 2
                ? joined(groups, 0, groups.length)
                : joined(groups, 0, start) + "::" + joined(groups, start + length, groups.length);
    }

    private static String joined(int[] groups, int from, int to) {
        var joiner = new StringJoiner(":");
        for (var i = from; i < to; i++) {
            joiner.add(Integer.toHexString(groups[i]));
        }
        return joiner.toString();
    }
}
