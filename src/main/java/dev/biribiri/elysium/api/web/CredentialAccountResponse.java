package dev.biribiri.elysium.api.web;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import dev.biribiri.elysium.actor.Profile;
import dev.biribiri.elysium.content.OtherQuotes;
import dev.biribiri.elysium.content.QuotePolicy;
import io.swagger.v3.oas.annotations.media.Schema;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

import java.util.List;

/**
 * Mastodon's CredentialAccount entity: an Account, plus what its owner needs to edit it. The default visibility and
 * language in {@code source} don't exist yet, so they hold the values a new account would have.
 */
@Schema(name = "CredentialAccount", description = """
        Mastodon's CredentialAccount entity: an Account, plus `source`, which has the note and fields as they were \
        written. `privacy` and `language` in `source` don't exist yet, so they have the values a new account would \
        have.""")
record CredentialAccountResponse(@JsonUnwrapped AccountResponse account, Source source) {

    /**
     * @param followRequests how many requests to follow the account are waiting for it
     */
    static CredentialAccountResponse from(
            AccountResponse account, Profile profile, long followRequests, QuotePolicy quotePolicy,
            OtherQuotes quoteOthers, boolean sensitive) {
        var fields = profile.fields().stream().map(field -> AccountResponse.Field.of(field, field.value())).toList();
        return new CredentialAccountResponse(
                account, new Source("public", sensitive, "", profile.note(), fields, followRequests, profile.discoverable(),
                quotePolicy.value(), quoteOthers.value()));
    }

    /**
     * @param note   as it was written, rather than as HTML
     * @param fields with their values as they were written
     */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record Source(
            String privacy,
            @Schema(description = """
                    Whether the media in the account's new and edited statuses is always marked sensitive, whatever \
                    the client asks for. An admin can also have it marked, which isn't shown here.""")
            boolean sensitive,
            String language,
            String note,
            List<AccountResponse.Field> fields,
            long followRequestsCount,
            @Schema(description = "Whether the account is listed in the directory.")
            boolean discoverable,
            @Schema(allowableValues = {"public", "followers", "nobody"},
                    description = """
                            Whose quotes of the account's new statuses are approved automatically when the client \
                            doesn't say.""")
            String quotePolicy,
            @Schema(allowableValues = {"reject", "review"}, description = """
                    Not in Mastodon. Whether the quotes of the account's new statuses that aren't approved \
                    automatically are rejected, or wait for it to review them, when the client doesn't say.""")
            String quoteOthers
    ) {
    }
}
