package dev.biribiri.elysium.api.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import dev.biribiri.elysium.content.Trends;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

import java.net.URI;
import java.util.List;

/**
 * Mastodon's Trends::Link entity. Pages aren't fetched, so its preview card fields are filler.
 *
 * @param missingAttribution only for a logged-in viewer, as on Mastodon
 */
@Schema(name = "TrendLink", description = "A shared link with seven days of use. The title is the URL and the provider "
        + "name is its host. Page metadata is empty because Elysium does not fetch the page.")
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
record TrendLinkResponse(
        String url,
        String title,
        String description,
        @Nullable String language,
        String type,
        String authorName,
        String authorUrl,
        String providerName,
        String providerUrl,
        String html,
        int width,
        int height,
        @Nullable String image,
        String imageDescription,
        String embedUrl,
        @Nullable String blurhash,
        @Nullable String publishedAt,
        List<Author> authors,
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable Boolean missingAttribution,
        List<TagResponse.History> history) {

    @Schema(name = "PreviewCardAuthor")
    record Author(String name, String url, AccountResponse account) {
    }

    static TrendLinkResponse from(Trends.Sharing link, boolean hasViewer) {
        var url = link.value();
        return new TrendLinkResponse(url, url, "", null, "link", "", "", URI.create(url).getHost(), "", "", 0, 0,
                null, "", "", null, null, List.of(), hasViewer ? Boolean.FALSE : null,
                link.history().stream().map(TagResponse.History::from).toList());
    }
}
