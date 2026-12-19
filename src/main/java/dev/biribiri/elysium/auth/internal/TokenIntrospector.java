package dev.biribiri.elysium.auth.internal;

import dev.biribiri.elysium.actor.ActiveAccounts;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.auth.TokenPrincipal;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2AuthenticatedPrincipal;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.security.oauth2.server.resource.introspection.BadOpaqueTokenException;
import org.springframework.security.oauth2.server.resource.introspection.OpaqueTokenIntrospector;
import org.springframework.stereotype.Component;

import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Checks bearer tokens directly against the authorization database.
 */
@Component
class TokenIntrospector implements OpaqueTokenIntrospector {

    private final OAuth2AuthorizationService authorizations;
    private final ActorService actors;
    private final LocalAccounts accounts;
    private final ActiveAccounts activeAccounts;
    private final SignUps signUps;

    TokenIntrospector(
            OAuth2AuthorizationService authorizations,
            ActorService actors,
            LocalAccounts accounts,
            ActiveAccounts activeAccounts,
            SignUps signUps) {
        this.authorizations = authorizations;
        this.actors = actors;
        this.accounts = accounts;
        this.activeAccounts = activeAccounts;
        this.signUps = signUps;
    }

    @Override
    public OAuth2AuthenticatedPrincipal introspect(String token) {
        var authorization = authorizations.findByToken(token, OAuth2TokenType.ACCESS_TOKEN);
        if (authorization == null) {
            throw new BadOpaqueTokenException("Unknown access token");
        }
        var accessToken = authorization.getToken(OAuth2AccessToken.class);
        if (accessToken == null || !accessToken.isActive()) {
            throw new BadOpaqueTokenException("Inactive access token");
        }

        var actorId = actorId(authorization);
        var access = actorId.flatMap(accounts::tokenAccess);
        if (access.filter(LocalAccounts.TokenAccess::disabled).isPresent()) {
            throw UnusableLoginTokenException.disabled();
        }
        actorId.ifPresent(activeAccounts::recordUse);
        return new TokenPrincipal(
                authorization.getRegisteredClientId(),
                actorId,
                effectiveScopes(accessToken.getToken().getScopes(), access),
                Objects.requireNonNull(accessToken.getToken().getIssuedAt(), "This server's tokens have an issue time"),
                Objects.requireNonNull(accessToken.getToken().getExpiresAt(), "This server's tokens expire"),
                authorization.getId(),
                access.map(found -> found.role().permissions()).orElse(Set.of()));
    }

    /**
     * Admin scopes only work while the token's user has a role with permissions, which is checked here so that removing the
     * role applies to tokens straight away. Each endpoint also checks the permission it needs, from the principal's
     * permissions, which are read here too. App tokens have no user, and anyone can register an app with any scopes and get
     * one, so they never have admin access.
     *
     * @param access what the token's account may do, read once for this and for whether its logins are disabled
     */
    private static Set<String> effectiveScopes(Set<String> granted, Optional<LocalAccounts.TokenAccess> access) {
        var scopes = OAuthScopes.expand(granted);
        if (scopes.stream().noneMatch(OAuthScopes::isAdmin) || access.filter(found -> found.role().isStaff()).isPresent()) {
            return scopes;
        }
        return OAuthScopes.withoutAdmin(scopes);
    }

    /**
     * App tokens record the client as their principal, so that name can only be read as an actor on a user token. Tokens
     * have no foreign key to their actor, so a user token can outlive its account, and checking that here means no
     * endpoint has to. A token can also come before its account, from {@link SignUpTokens}, and the sign-up it waits
     * for is only looked up once no account is found, so that working tokens don't pay for it.
     */
    private Optional<UUID> actorId(OAuth2Authorization authorization) {
        if (!AuthorizationGrantType.AUTHORIZATION_CODE.equals(authorization.getAuthorizationGrantType())) {
            return Optional.empty();
        }
        var actorId = UUID.fromString(authorization.getPrincipalName());
        if (actors.findLocalById(actorId).isEmpty()) {
            signUps.waiting(actorId).ifPresent(waiting -> {
                throw UnusableLoginTokenException.pending(waiting);
            });
            // The sign-up may have become the account between the two reads, and a 401 would log the app out.
            if (actors.findLocalById(actorId).isEmpty()) {
                throw new BadOpaqueTokenException("The account for this access token no longer exists");
            }
        }
        return Optional.of(actorId);
    }
}
