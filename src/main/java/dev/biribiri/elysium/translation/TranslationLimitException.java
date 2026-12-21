package dev.biribiri.elysium.translation;

import dev.biribiri.elysium.ratelimit.RateLimiter;

import java.time.Duration;

/**
 * The account has asked for too many new translations.
 */
public class TranslationLimitException extends RuntimeException {

    private final Duration retryAfter;

    public TranslationLimitException(Duration retryAfter) {
        super("Too many requests");
        this.retryAfter = retryAfter;
    }

    /**
     * The value for the response's {@code Retry-After} header. It's worked out here because callers outside this module
     * may not be able to use {@code ratelimit}.
     */
    public String retryAfterSeconds() {
        return RateLimiter.retryAfterSeconds(retryAfter);
    }
}
