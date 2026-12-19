package dev.biribiri.elysium.auth.internal;

import dev.biribiri.elysium.auth.Permission;
import dev.biribiri.elysium.auth.Role;
import org.springframework.security.authentication.AuthenticationTrustResolver;
import org.springframework.security.authentication.AuthenticationTrustResolverImpl;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import org.springframework.stereotype.Component;

import java.util.UUID;
import java.util.function.Predicate;

/**
 * Allows browser logins to the admin pages by what their role lets them do right now. {@code hasRole} would use the
 * authorities a login session was created with, so someone whose role was removed would keep access for as long as that
 * session lasts.
 */
@Component
class PermissionAccess {

    private final LocalAccounts accounts;
    private final AuthenticationTrustResolver trustResolver = new AuthenticationTrustResolverImpl();

    PermissionAccess(LocalAccounts accounts) {
        this.accounts = accounts;
    }

    /**
     * Allows accounts whose role has this permission.
     */
    AuthorizationManager<RequestAuthorizationContext> require(Permission permission) {
        return allowing(role -> role.can(permission));
    }

    /**
     * Allows accounts with any permission, for the page that links to the others.
     */
    AuthorizationManager<RequestAuthorizationContext> staff() {
        return allowing(Role::isStaff);
    }

    /**
     * Allows only accounts with every permission, for an admin page that hasn't been given a permission of its own.
     */
    AuthorizationManager<RequestAuthorizationContext> all() {
        return allowing(role -> role.permissions().containsAll(Role.ADMIN.permissions()));
    }

    /**
     * The current role of a browser login, or {@link Role#USER} for an anonymous visitor.
     */
    Role roleOf(Authentication authentication) {
        // A logged in user's name is their actor ID: see LocalAccounts.loadUserByUsername.
        return trustResolver.isAuthenticated(authentication)
                ? accounts.roleOf(UUID.fromString(authentication.getName()))
                : Role.USER;
    }

    private AuthorizationManager<RequestAuthorizationContext> allowing(Predicate<Role> allowed) {
        return (authentication, context) -> new AuthorizationDecision(allowed.test(roleOf(authentication.get())));
    }
}
