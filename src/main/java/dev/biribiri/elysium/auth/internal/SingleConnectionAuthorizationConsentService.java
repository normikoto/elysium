package dev.biribiri.elysium.auth.internal;

import org.jspecify.annotations.Nullable;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationConsent;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationConsentService;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Runs each call in a transaction, for the same reason as {@link SingleConnectionAuthorizationService}. Saving a consent
 * also marks its client as authorized.
 */
class SingleConnectionAuthorizationConsentService implements OAuth2AuthorizationConsentService {

    private final OAuth2AuthorizationConsentService delegate;
    private final TransactionTemplate transaction;
    private final AuthorizedClients authorizedClients;

    SingleConnectionAuthorizationConsentService(
            OAuth2AuthorizationConsentService delegate, TransactionTemplate transaction,
            AuthorizedClients authorizedClients) {
        this.delegate = delegate;
        this.transaction = transaction;
        this.authorizedClients = authorizedClients;
    }

    @Override
    public void save(OAuth2AuthorizationConsent consent) {
        transaction.executeWithoutResult(status -> {
            authorizedClients.lock(consent.getRegisteredClientId());
            authorizedClients.markAuthorized(consent.getRegisteredClientId());
            delegate.save(consent);
        });
    }

    @Override
    public void remove(OAuth2AuthorizationConsent consent) {
        transaction.executeWithoutResult(status -> delegate.remove(consent));
    }

    @Override
    public @Nullable OAuth2AuthorizationConsent findById(String registeredClientId, String principalName) {
        return transaction.execute(status -> delegate.findById(registeredClientId, principalName));
    }
}
