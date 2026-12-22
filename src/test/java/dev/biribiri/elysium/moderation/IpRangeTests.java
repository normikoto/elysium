package dev.biribiri.elysium.moderation;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.jspecify.annotations.Nullable;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class IpRangeTests {

    @ParameterizedTest
    @CsvSource({
            "192.0.2.1, 192.0.2.1/32",
            "' 192.0.2.1 ', 192.0.2.1/32",
            "192.0.2.77/24, 192.0.2.0/24",
            "192.0.2.255/31, 192.0.2.254/31",
            "10.1.2.3/0, 0.0.0.0/0",
            "2001:DB8::1, 2001:db8::1/128",
            "2001:db8:0:0:1:0:0:1/64, 2001:db8::/64",
            "2001:db8:ffff::/33, 2001:db8:8000::/33",
            "::/0, ::/0",
            "::1, ::1/128",
            "1:0:2:3:4:5:6:7, 1:0:2:3:4:5:6:7/128",
            "::192.0.2.1, ::c000:201/128",
            "::ffff:192.0.2.1, 192.0.2.1/32",
    })
    void readsAddressesAndRanges(String text, String expected) {
        var range = IpRange.parse(text);

        assertThat(range).hasToString(expected);
        assertThat(IpRange.parse(range.toString())).isEqualTo(range);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " ", "example.com", "10.1", "16909060", "256.0.0.1", "192.0.2.1/33", "192.0.2.1/-1",
            "192.0.2.1/", "192.0.2.1/24/8", "192.0.2.1/255.255.255.0", "192.0.2.1:80", "2001:db8::/129", "2001:db8:::1",
            "fe80::1%eth0", "[::1]", "::ffff:192.0.2.1/120", "/24"})
    void refusesAnythingElse(@Nullable String text) {
        assertThatThrownBy(() -> IpRange.parse(text)).isInstanceOf(InvalidIpBlockException.class);
    }

    @ParameterizedTest
    @CsvSource({
            "192.0.2.0/25, 192.0.2.127, true",
            "192.0.2.0/25, 192.0.2.128, false",
            "0.0.0.0/0, 203.0.113.1, true",
            "0.0.0.0/0, 2001:db8::1, false",
            "::/0, 203.0.113.1, false",
            "2001:db8::/64, 2001:db8::ffff:1, true",
            "2001:db8::/64, 2001:db8:0:1::1, false",
            "192.0.2.1, ::ffff:192.0.2.1, true",
            "fe80::/10, fe80::1%eth0, true",
    })
    void coversTheAddressesInIt(String range, String address, boolean covered) {
        assertThat(IpRange.parse(range).covers(IpRange.parseAddress(address).orElseThrow())).isEqualTo(covered);
    }

    @Test
    void aRemoteAddressCanBeSomethingElse() {
        assertThat(IpRange.parseAddress("localhost")).isEmpty();
    }
}
