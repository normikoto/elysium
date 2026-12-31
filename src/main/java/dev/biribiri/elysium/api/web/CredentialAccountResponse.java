package dev.biribiri.elysium.api.web;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import dev.biribiri.elysium.actor.Profile;
import dev.biribiri.elysium.content.OtherQuotes;
import dev.biribiri.elysium.content.QuotePolicy;
import dev.biribiri.elysium.content.Visibility;
import io.swagger.v3.oas.annotations.media.Schema;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

import java.util.List;
import java.util.Optional;

/**
 * Mastodon's CredentialAccount entity: an Account, plus what its owner needs to edit it.
 */
@Schema(name = "CredentialAccount", description = """
        Mastodon's CredentialAccount entity: an Account, plus `source`, which has the note and fields as they were \
        written, and the account's posting defaults.""")
record CredentialAccountResponse(@JsonUnwrapped AccountResponse account, Source source) {

    /**
     * @param showRole       whether the user chose to show their role, whatever it is
     * @param followRequests how many requests to follow the account are waiting for it
     */
    static CredentialAccountResponse from(
            AccountResponse account, Profile profile, boolean showRole, long followRequests, QuotePolicy quotePolicy,
            OtherQuotes quoteOthers, boolean sensitive, Visibility privacy, Optional<String> language) {
        var fields = profile.fields().stream().map(field -> AccountResponse.Field.of(field, field.value())).toList();
        return new CredentialAccountResponse(
                account, new Source(privacy.value(), sensitive, language.orElse(""), profile.note(), fields, followRequests,
                Boolean.TRUE.equals(account.hideCollections()), profile.discoverable(), profile.indexable(),
                quotePolicy.value(), quoteOthers.value(),
                new SourcePleroma(showRole, false, profile.discoverable(), profile.bot() ? "Service" : "Person", "en")));
    }

    /**
     * @param note   as it was written, rather than as HTML
     * @param fields with their values as they were written
     */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record Source(
            @Schema(allowableValues = {"public", "unlisted", "private"}, description = """
                    The visibility of the account's new statuses and boosts when the client doesn't say.""")
            String privacy,
            @Schema(description = """
                    Whether the media in the account's new and edited statuses is always marked sensitive, whatever \
                    the client asks for. An admin can also have it marked, which isn't shown here.""")
            boolean sensitive,
            @Schema(description = """
                    The language code of the account's new statuses when the client doesn't say, or empty for none.""")
            String language,
            String note,
            List<AccountResponse.Field> fields,
            long followRequestsCount,
            @Schema(description = """
                    Whether the account hides who's in its followers and following from everyone else.""")
            boolean hideCollections,
            @Schema(description = "Whether the account is listed in the directory.")
            boolean discoverable,
            @Schema(description = "Whether anyone's search can find the account's public statuses.")
            boolean indexable,
            @Schema(allowableValues = {"public", "followers", "nobody"},
                    description = """
                            Whose quotes of the account's new statuses are approved automatically when the client \
                            doesn't say.""")
            String quotePolicy,
            @Schema(allowableValues = {"reject", "review"}, description = """
                    Not in Mastodon. Whether the quotes of the account's new statuses that aren't approved \
                    automatically are rejected, or wait for it to review them, when the client doesn't say.""")
            String quoteOthers,
            SourcePleroma pleroma
    ) {
    }

    /**
     * Pleroma's settings in {@code source}, which its clients read to show the user's settings and send back.
     */
    @Schema(name = "SourcePleroma", description = "Pleroma's settings in `source`.")
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record SourcePleroma(
            @Schema(description = """
                    Whether the user chose to show their role on their profile. It's kept whatever the role is, and \
                    only shown if the role allows it.""")
            boolean showRole,
            @Schema(description = "Always false, since the formatting of statuses is always kept.")
            boolean noRichText,
            @Schema(description = "The same as `discoverable`.")
            boolean discoverable,
            @Schema(allowableValues = {"Person", "Service"}, description = "`Service` for a bot, and `Person` otherwise.")
            String actorType,
            @Schema(description = "The language of emails, which is always `en`.")
            String language) {
    }
}
