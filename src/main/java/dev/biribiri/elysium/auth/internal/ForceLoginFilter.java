package dev.biribiri.elysium.auth.internal;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpMethod;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher.pathPattern;

/**
 * Handles Mastodon's {@code force_login} on the authorization endpoint, which lets an app authorize another account from a
 * browser that's already logged in. The request is treated as if no one were logged in, so the client is still checked and the
 * user is then sent to the login page. The page they return to afterwards is the same request without {@code force_login}.
 *
 * <p>Not a bean, because Spring Boot would then also run it outside the security filter chains.
 */
class ForceLoginFilter extends OncePerRequestFilter {

    static final String PARAMETER = "force_login";

    private static final RequestMatcher AUTHORIZATION_REQUESTS = pathPattern(HttpMethod.GET, SecurityConfig.AUTHORIZE_PATH);

    /**
     * What Mastodon's {@code truthy_param?} reads as false. A missing or empty value is false too.
     */
    private static final Set<String> FALSE = Set.of("0", "f", "false", "off");

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !AUTHORIZATION_REQUESTS.matches(request) || !isTrue(request.getParameter(PARAMETER));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        // Only for this request: the session keeps its login, so a link from another site can't log anyone out, and someone
        // who leaves the login page is still logged in as before. Nothing saves this context.
        var contexts = SecurityContextHolder.getContextHolderStrategy();
        contexts.setContext(contexts.createEmptyContext());
        // The login page returns to the page saved from this request, which would otherwise ask for a login again.
        chain.doFilter(new WithoutForceLogin(request), response);
    }

    private static boolean isTrue(@Nullable String value) {
        return value != null && !value.isBlank() && !FALSE.contains(value.strip().toLowerCase(Locale.ROOT));
    }

    /**
     * The request without {@code force_login}, in its parameters and its query string. The rest of the query is kept as it
     * was sent, since the saved page has to match the request that returns to it.
     */
    private static final class WithoutForceLogin extends HttpServletRequestWrapper {

        private final @Nullable String queryString;
        private final Map<String, String[]> parameters;

        WithoutForceLogin(HttpServletRequest request) {
            super(request);
            var query = request.getQueryString();
            if (query == null) {
                this.queryString = null;
            } else {
                var kept = Stream.of(query.split("&"))
                        .filter(part -> !PARAMETER.equals(name(part)))
                        .collect(Collectors.joining("&"));
                this.queryString = kept.isEmpty() ? null : kept;
            }
            var parameters = new LinkedHashMap<>(request.getParameterMap());
            parameters.remove(PARAMETER);
            this.parameters = Collections.unmodifiableMap(parameters);
        }

        private static String name(String part) {
            var equals = part.indexOf('=');
            var name = equals < 0 ? part : part.substring(0, equals);
            try {
                return URLDecoder.decode(name, StandardCharsets.UTF_8);
            } catch (IllegalArgumentException e) {
                // A broken escape isn't force_login, and the authorization endpoint decides what to do with it.
                return name;
            }
        }

        @Override
        public @Nullable String getQueryString() {
            return queryString;
        }

        @Override
        public @Nullable String getParameter(String name) {
            var values = parameters.get(name);
            return values == null || values.length == 0 ? null : values[0];
        }

        @Override
        public Map<String, String[]> getParameterMap() {
            return parameters;
        }

        @Override
        public Enumeration<String> getParameterNames() {
            return Collections.enumeration(parameters.keySet());
        }

        @Override
        public String @Nullable [] getParameterValues(String name) {
            return parameters.get(name);
        }
    }
}
