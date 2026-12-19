package dev.biribiri.elysium.auth;

import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.OAuth2AuthenticatedPrincipal;
import org.springframework.security.oauth2.core.OAuth2TokenIntrospectionClaimNames;

import java.time.Instant;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Who a bearer token belongs to.
 *
 * @param applicationId the application that holds the token
 * @param actorId       the user who approved the token, or empty for an app token
 * @param scopes        everything the token grants, including the granular scopes of any broad ones
 * @param issuedAt      when the token was issued
 * @param expiresAt     when the token expires
 * @param authorizationId the grant that holds the token, which other modules can store instead of the token itself
 * @param permissions   what the token's user may do now, going by their role. An endpoint for staff needs one of these
 *                      as well as a scope, since a scope only says what the user let the application do.
 */
public record TokenPrincipal(
        String applicationId,
        Optional<UUID> actorId,
        Set<String> scopes,
        Instant issuedAt,
        Instant expiresAt,
        String authorizationId,
        Set<Permission> permissions
) implements OAuth2AuthenticatedPrincipal {

    @Override
    public String getName() {
        return actorId.map(UUID::toString).orElse(applicationId);
    }

    @Override
    public Map<String, Object> getAttributes() {
        return Map.of(
                OAuth2TokenIntrospectionClaimNames.IAT, issuedAt,
                OAuth2TokenIntrospectionClaimNames.EXP, expiresAt);
    }

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return Stream.concat(
                        scopes.stream().map(scope -> new SimpleGrantedAuthority("SCOPE_" + scope)),
                        permissions.stream().map(permission -> new SimpleGrantedAuthority("PERMISSION_" + permission.name())))
                .collect(Collectors.toUnmodifiableSet());
    }
}
