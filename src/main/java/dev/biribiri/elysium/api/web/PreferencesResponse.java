package dev.biribiri.elysium.api.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import dev.biribiri.elysium.content.QuotePolicy;
import dev.biribiri.elysium.content.Visibility;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

/**
 * Mastodon's Preferences entity. The settings other than the visibility, quote policy, and sensitive media don't exist
 * yet, so they hold what {@link CredentialAccountResponse}'s {@code source} reports, or Mastodon's defaults for those it doesn't have, so that
 * the two never disagree.
 */
@Schema(name = "Preferences", description = """
        Mastodon's Preferences entity. Only `posting:default:visibility`, `posting:default:quote_policy`, and \
        `posting:default:sensitive` can be changed, through `source[privacy]`, `source[quote_policy]`, and \
        `source[sensitive]`. The other settings don't exist yet, so they have the values a new account would have on \
        Mastodon.""")
record PreferencesResponse(
        @Schema(allowableValues = {"public", "unlisted", "private"}, description = """
                The visibility of new statuses and boosts when the client doesn't say.""")
        @JsonProperty("posting:default:visibility") String visibility,
        @Schema(description = "Whether the media in new and edited statuses is always marked sensitive, whatever the "
                + "client asks for.")
        @JsonProperty("posting:default:sensitive") boolean sensitive,
        @Schema(description = "Always null, for no default.", nullable = true)
        @JsonInclude(JsonInclude.Include.ALWAYS)
        @JsonProperty("posting:default:language") @Nullable String language,
        @Schema(allowableValues = {"public", "followers", "nobody"})
        @JsonProperty("posting:default:quote_policy") String quotePolicy,
        @Schema(allowableValues = {"default", "show_all", "hide_all"})
        @JsonProperty("reading:expand:media") String expandMedia,
        @JsonProperty("reading:expand:spoilers") boolean expandSpoilers,
        @JsonProperty("reading:autoplay:gifs") boolean autoplayGifs) {

    static PreferencesResponse from(Visibility visibility, QuotePolicy quotePolicy, boolean sensitive) {
        return new PreferencesResponse(visibility.value(), sensitive, null, quotePolicy.value(), "default", false, false);
    }
}
