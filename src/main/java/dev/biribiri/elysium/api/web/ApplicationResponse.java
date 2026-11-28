package dev.biribiri.elysium.api.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import dev.biribiri.elysium.auth.ClientApplication;
import dev.biribiri.elysium.auth.ClientRegistrations.NewClient;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * Mastodon's Application entity. The credentials are only included when an application is first registered, which makes
 * it a CredentialApplication.
 *
 * @param redirectUri the redirect URIs joined by newlines, which Mastodon has deprecated but older clients still read
 */
@JsonInclude(JsonInclude.Include.NON_ABSENT)
@Schema(name = "Application", description = """
        Mastodon's Application entity, which is a CredentialApplication, with `client_id` and `client_secret`, only \
        when it's first registered.""")
record ApplicationResponse(
        String id,
        String name,
        @JsonInclude(JsonInclude.Include.ALWAYS) @Nullable String website,
        List<String> scopes,
        @JsonProperty("redirect_uri") String redirectUri,
        @JsonProperty("redirect_uris") List<String> redirectUris,
        @JsonProperty("client_id") @Nullable String clientId,
        @JsonProperty("client_secret") @Nullable String clientSecret,
        @JsonProperty("client_secret_expires_at") @Nullable Integer clientSecretExpiresAt,
        @Schema(description = "The server's key for push subscriptions, which Mastodon has deprecated in favour of "
                + "`configuration.vapid.public_key` in the v2 instance.")
        @JsonProperty("vapid_key") String vapidKey
) {

    static ApplicationResponse from(ClientApplication application, String vapidKey) {
        return new ApplicationResponse(
                application.id(),
                application.name(),
                application.website(),
                application.scopes(),
                String.join("\n", application.redirectUris()),
                application.redirectUris(),
                null,
                null,
                null,
                vapidKey);
    }

    static ApplicationResponse withCredentials(NewClient client, String vapidKey) {
        var application = client.application();
        return new ApplicationResponse(
                application.id(),
                application.name(),
                application.website(),
                application.scopes(),
                String.join("\n", application.redirectUris()),
                application.redirectUris(),
                application.clientId(),
                client.clientSecret(),
                0,
                vapidKey);
    }
}
