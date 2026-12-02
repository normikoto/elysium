package dev.biribiri.elysium.auth.internal;

import dev.biribiri.elysium.ratelimit.RateLimiter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.AuthenticationTrustResolver;
import org.springframework.security.authentication.AuthenticationTrustResolverImpl;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Turns away client API requests without a token once their address is over {@link AnonymousApiLimit}. It runs after
 * the token is checked, so a request with an invalid token still gets 401, and before authorization, so requests for
 * endpoints that need a token count too. This must not be a bean, because Spring Boot would then also run it outside the
 * security filter chain.
 */
class AnonymousApiLimitFilter extends OncePerRequestFilter {

    private final AnonymousApiLimit limit;
    private final OAuthResponses responses;
    private final AuthenticationTrustResolver trust = new AuthenticationTrustResolverImpl();

    AnonymousApiLimitFilter(AnonymousApiLimit limit, OAuthResponses responses) {
        this.limit = limit;
        this.responses = responses;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || trust.isAnonymous(authentication)) {
            var wait = limit.tryRequest(request);
            if (wait.isPresent()) {
                responses.tooManyRequests(response, RateLimiter.retryAfterSeconds(wait.get()));
                return;
            }
        }
        chain.doFilter(request, response);
    }
}
