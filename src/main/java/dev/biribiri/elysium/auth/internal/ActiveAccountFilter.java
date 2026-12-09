package dev.biribiri.elysium.auth.internal;

import dev.biribiri.elysium.actor.ActiveAccounts;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.actor.Ids;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Objects;
import java.util.UUID;

/**
 * Ends a login session that outlived what it depends on: an account that's since been suspended, disabled, or deleted, or a
 * password that's since been replaced. Those all delete the account's sessions, but a login that's still in progress at that moment saves its
 * session afterward, so this looks at the database on each request. It also ends a session that's lost the ID it logged in with:
 * see {@link LoginGenerationFilter}. Only requests with a session pay for this. A browser that's logged in sends it with every
 * page, and status pages show what that account can see, so this also keeps a suspended account from reading them. A session
 * that's still valid counts as the account's use of the server, for {@link ActiveAccounts}.
 *
 * <p>Not a bean, because Spring Boot would then also run it outside of the security filter chains.
 */
class ActiveAccountFilter extends OncePerRequestFilter {

    private final ActorService actors;
    private final LocalAccounts accounts;
    private final ActiveAccounts activeAccounts;

    ActiveAccountFilter(ActorService actors, LocalAccounts accounts, ActiveAccounts activeAccounts) {
        this.actors = actors;
        this.accounts = accounts;
        this.activeAccounts = activeAccounts;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        // A logged in user's name is their actor ID: see LocalAccounts.loadUserByUsername.
        if (authentication instanceof UsernamePasswordAuthenticationToken login) {
            Ids.parse(login.getName()).ifPresent(id -> {
                if (hasEnded(id, request)) {
                    SecurityContextHolder.setContext(SecurityContextHolder.createEmptyContext());
                    var session = request.getSession(false);
                    if (session != null) {
                        session.invalidate();
                    }
                } else {
                    activeAccounts.recordUse(id);
                }
            });
        }
        chain.doFilter(request, response);
    }

    private boolean hasEnded(UUID actorId, HttpServletRequest request) {
        if (actors.findLocalById(actorId).isEmpty()) {
            return true;
        }
        var session = request.getSession(false);
        return session != null && (!LoginGenerationFilter.hasLoginId(session) || !Objects.equals(
                LoginGenerationFilter.generationOf(session), accounts.loginGeneration(actorId).orElse(null)));
    }
}
