package dev.biribiri.elysium.auth.internal;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.util.ServletRequestPathUtils;

import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Matches requests that nothing would serve, so that denying one answers 404, as it would if it were allowed. A 403
 * would tell a prober that the path exists. Only asked once a request has been denied, so allowed requests don't pay for
 * the lookup.
 */
final class UnmappedRequests implements RequestMatcher {

    private static final Logger log = LoggerFactory.getLogger(UnmappedRequests.class);

    private final ObjectProvider<HandlerMapping> handlerMappings;
    private final RequestMatcher handledByFilters;

    /**
     * @param handledByFilters requests that a security filter serves rather than Spring MVC, such as logging in, which
     *                         would otherwise look unmapped
     */
    UnmappedRequests(ObjectProvider<HandlerMapping> handlerMappings, RequestMatcher handledByFilters) {
        this.handlerMappings = handlerMappings;
        this.handledByFilters = handledByFilters;
    }

    @Override
    public boolean matches(HttpServletRequest request) {
        if (handledByFilters.matches(request)) {
            return false;
        }
        var lookup = new SeparateAttributes(request);
        ServletRequestPathUtils.parseAndCache(lookup);
        // The same mappings, in the same order, that the DispatcherServlet asks.
        for (var mapping : (Iterable<HandlerMapping>) handlerMappings.orderedStream()::iterator) {
            try {
                if (mapping.getHandler(lookup) != null) {
                    return false;
                }
            } catch (Exception e) {
                // A mapping that knows the path but refuses the request, such as for its method, means the path exists.
                // Anything else is unexpected, but answering 403 is still safe, so it's only logged in case it starts
                // hiding every 404.
                if (!(e instanceof ServletException)) {
                    log.debug("Couldn't tell whether {} exists", request.getRequestURI(), e);
                }
                return false;
            }
        }
        return true;
    }

    static AuthenticationEntryPoint notFoundEntryPoint() {
        return (_, response, _) -> response.sendError(HttpServletResponse.SC_NOT_FOUND);
    }

    static AccessDeniedHandler notFoundHandler() {
        return (_, response, _) -> response.sendError(HttpServletResponse.SC_NOT_FOUND);
    }

    /**
     * Keeps what the mappings record about a match, such as its path variables, off the real request, which then goes on
     * to the error page.
     */
    private static final class SeparateAttributes extends HttpServletRequestWrapper {

        private final Map<String, Object> set = new HashMap<>();
        private final Set<String> removed = new HashSet<>();

        SeparateAttributes(HttpServletRequest request) {
            super(request);
        }

        @Override
        public @Nullable Object getAttribute(String name) {
            if (set.containsKey(name)) {
                return set.get(name);
            }
            return removed.contains(name) ? null : super.getAttribute(name);
        }

        @Override
        public Enumeration<String> getAttributeNames() {
            var names = new HashSet<>(Collections.list(super.getAttributeNames()));
            names.removeAll(removed);
            names.addAll(set.keySet());
            return Collections.enumeration(names);
        }

        @Override
        public void setAttribute(String name, @Nullable Object value) {
            if (value == null) {
                removeAttribute(name);
                return;
            }
            set.put(name, value);
            removed.remove(name);
        }

        @Override
        public void removeAttribute(String name) {
            set.remove(name);
            removed.add(name);
        }
    }
}
