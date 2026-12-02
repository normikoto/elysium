package dev.biribiri.elysium.auth.internal;

import com.github.benmanes.caffeine.cache.Ticker;
import dev.biribiri.elysium.ratelimit.ClientAddresses;
import dev.biribiri.elysium.ratelimit.RateLimiter;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Optional;

/**
 * Limits client API requests made without a token, per address. Anyone can make these, so without a limit one client
 * could page through every account and status the server knows. The limit is Mastodon's, so clients that work there
 * work here. Requests with a token aren't counted, since their apps and accounts are limited where they're made.
 */
@Component
class AnonymousApiLimit {

    static final int LIMIT = 300;
    static final Duration WINDOW = Duration.ofMinutes(5);

    private static final int MAX_TRACKED_KEYS = 100_000;

    private final boolean enabled;
    private final ClientAddresses clients;
    private final RateLimiter requestsByAddress;

    @Autowired
    AnonymousApiLimit(RateLimitProperties properties, ClientAddresses clients) {
        this(properties, clients, Ticker.systemTicker());
    }

    AnonymousApiLimit(RateLimitProperties properties, ClientAddresses clients, Ticker ticker) {
        this.enabled = properties.enabled();
        this.clients = clients;
        this.requestsByAddress = new RateLimiter(LIMIT, WINDOW, MAX_TRACKED_KEYS, ticker);
    }

    /**
     * Counts a request made without a token.
     *
     * @return how long to wait, if the request isn't allowed
     */
    Optional<Duration> tryRequest(HttpServletRequest request) {
        if (!enabled) {
            return Optional.empty();
        }
        // Taken before the proxy check, because it's what warns the operator about a misconfigured proxy.
        var address = clients.keyFor(request);
        // Behind a proxy that hides its clients' addresses, one busy client would lock every visitor out of the API.
        if (clients.seemsToBeAProxy(request)) {
            return Optional.empty();
        }
        if (requestsByAddress.tryAcquire(address).isPresent()) {
            return Optional.empty();
        }
        return Optional.of(requestsByAddress.timeUntilReset(address));
    }
}
