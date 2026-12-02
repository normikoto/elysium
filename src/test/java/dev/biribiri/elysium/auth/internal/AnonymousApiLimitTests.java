package dev.biribiri.elysium.auth.internal;

import dev.biribiri.elysium.actor.InstanceProperties;
import dev.biribiri.elysium.ratelimit.ClientAddresses;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import java.net.URI;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

class AnonymousApiLimitTests {

    private static final String ADDRESS = "203.0.113.1";

    private final AtomicLong now = new AtomicLong();

    @Test
    void limitsRequestsFromAnAddress() {
        var limit = limit(true, "https://example.com");
        useUp(limit, ADDRESS);

        assertThat(limit.tryRequest(request(ADDRESS))).contains(AnonymousApiLimit.WINDOW);
        assertThat(limit.tryRequest(request("203.0.113.2"))).isEmpty();
    }

    @Test
    void allowsRequestsAgainOnceTheWindowEnds() {
        var limit = limit(true, "https://example.com");
        useUp(limit, ADDRESS);

        now.addAndGet(AnonymousApiLimit.WINDOW.toNanos());

        assertThat(limit.tryRequest(request(ADDRESS))).isEmpty();
    }

    @Test
    void countsAnIpv6NetworkAsOneAddress() {
        var limit = limit(true, "https://example.com");
        useUp(limit, "2001:db8::1");

        assertThat(limit.tryRequest(request("2001:db8::2"))).isPresent();
    }

    @Test
    void skipsWhatSeemsToBeAProxyOnAPublicServer() {
        var limit = limit(true, "https://example.com");
        useUp(limit, "10.0.0.1");

        assertThat(limit.tryRequest(request("10.0.0.1"))).isEmpty();
    }

    @Test
    void doesNothingWhenTurnedOff() {
        var limit = limit(false, "https://example.com");
        useUp(limit, ADDRESS);

        assertThat(limit.tryRequest(request(ADDRESS))).isEmpty();
    }

    private static void useUp(AnonymousApiLimit limit, String address) {
        for (var i = 0; i < AnonymousApiLimit.LIMIT; i++) {
            assertThat(limit.tryRequest(request(address))).isEmpty();
        }
    }

    private AnonymousApiLimit limit(boolean enabled, String baseUrl) {
        return new AnonymousApiLimit(
                new RateLimitProperties(enabled),
                new ClientAddresses(new InstanceProperties(URI.create(baseUrl))),
                now::get);
    }

    private static MockHttpServletRequest request(String address) {
        var request = new MockHttpServletRequest("GET", "/api/v1/accounts/lookup");
        request.setRemoteAddr(address);
        return request;
    }
}
