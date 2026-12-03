package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.actor.InstanceProperties;
import dev.biribiri.elysium.content.CustomEmojis;
import io.swagger.v3.oas.annotations.ExternalDocumentation;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The server's custom emoji, at Mastodon's path and at the paths Pleroma's clients read.
 */
@RestController
@Tag(name = "Custom emoji", description = "The server's own custom emoji.",
        externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "custom_emojis/"))
public class CustomEmojisController {

    private static final String PLEROMA_DOCS = "https://docs.akkoma.dev/stable/development/API/pleroma_api/#apiv1pleromaemoji";

    private static final String PLEROMA_DESCRIPTION = """
            The emoji that pickers show, by shortcode, in order of shortcode. No token is required. Pleroma and Akkoma \
            frontends read this rather than `GET /api/v1/custom_emojis`. Differences from Pleroma: emoji hidden from \
            the picker are left out, an emoji's category is its pack, and the images are WebP.""";

    private static final String PLEROMA_RESPONSE = "The server's custom emoji, by shortcode.";

    private final CustomEmojis emojis;
    private final InstanceProperties instance;

    CustomEmojisController(CustomEmojis emojis, InstanceProperties instance) {
        this.emojis = emojis;
        this.instance = instance;
    }

    @GetMapping("/api/v1/custom_emojis")
    @Operation(
            operationId = "listCustomEmojis",
            summary = "View the server's custom emoji",
            description = """
                    Every custom emoji an admin has added, ordered by shortcode, including those hidden from the \
                    picker. No token is required. Differences from Mastodon: there are no disabled emoji, since an \
                    admin removes one instead, and the images are WebP.""",
            externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "custom_emojis/#get"),
            responses = @ApiResponse(responseCode = "200", description = "The server's custom emoji."))
    public List<CustomEmojiResponse> list() {
        return CustomEmojiResponse.of(emojis.listLocal(), instance);
    }

    @GetMapping("/api/v1/pleroma/emoji")
    @Operation(
            operationId = "listPleromaEmoji",
            summary = "View the server's custom emoji, as Pleroma lists them",
            description = PLEROMA_DESCRIPTION,
            externalDocs = @ExternalDocumentation(url = PLEROMA_DOCS),
            responses = @ApiResponse(responseCode = "200", description = PLEROMA_RESPONSE))
    public Map<String, PleromaEmoji> listPleroma() {
        var listed = new LinkedHashMap<String, PleromaEmoji>();
        for (var emoji : emojis.listLocal()) {
            if (emoji.visibleInPicker()) {
                listed.put(emoji.shortcode(), new PleromaEmoji(emoji.url(instance).getRawPath(),
                        List.of("pack:" + (emoji.category() == null ? CustomEmojis.UNCATEGORIZED : emoji.category()))));
            }
        }
        return listed;
    }

    /**
     * Pleroma's older path, which clients made for older versions of Pleroma still read.
     */
    @GetMapping("/api/pleroma/emoji")
    @Operation(
            operationId = "listLegacyPleromaEmoji",
            summary = "View the server's custom emoji, at Pleroma's older path",
            description = "The same as `GET /api/v1/pleroma/emoji`. " + PLEROMA_DESCRIPTION,
            externalDocs = @ExternalDocumentation(url = PLEROMA_DOCS),
            responses = @ApiResponse(responseCode = "200", description = PLEROMA_RESPONSE))
    public Map<String, PleromaEmoji> listLegacyPleroma() {
        return listPleroma();
    }

    /**
     * The older path with a format suffix, which older versions of pleroma-fe read. Spring doesn't match suffixes, so it
     * needs a mapping of its own.
     */
    @GetMapping("/api/pleroma/emoji.json")
    @Operation(
            operationId = "listLegacyPleromaEmojiJson",
            summary = "View the server's custom emoji, at Pleroma's older path with a suffix",
            description = "The same as `GET /api/v1/pleroma/emoji`. " + PLEROMA_DESCRIPTION,
            externalDocs = @ExternalDocumentation(url = PLEROMA_DOCS),
            responses = @ApiResponse(responseCode = "200", description = PLEROMA_RESPONSE))
    public Map<String, PleromaEmoji> listLegacyPleromaJson() {
        return listPleroma();
    }

    /**
     * Pleroma gives the image as a path on the server, which pleroma-fe adds to the server's address itself, and an
     * emoji's pack as a {@code pack:} tag, which its picker groups by. akkoma-fe groups by the first tag, and its
     * picker breaks on an emoji with none, so one with no category gets the name the admin page gives it.
     */
    @Schema(name = "PleromaEmoji", description = "An emoji as Pleroma's `GET /api/v1/pleroma/emoji` lists it.")
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record PleromaEmoji(
            @Schema(description = "The image's path on this server.", example = "/media/0f3c9a.webp") String imageUrl,
            @Schema(description = "`pack:` and the emoji's category, or `pack:Uncategorized` for one with none.") List<String> tags) {
    }
}
