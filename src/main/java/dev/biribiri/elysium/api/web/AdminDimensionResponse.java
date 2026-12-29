package dev.biribiri.elysium.api.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

import java.util.List;

/**
 * Mastodon's Admin::Dimension entity, which breaks something down by a quality it has.
 */
@Schema(name = "AdminDimension", description = "Mastodon's Admin::Dimension entity.")
record AdminDimensionResponse(
        @Schema(description = "The key that was asked for.")
        String key,
        List<Item> data) {

    /**
     * @param humanValue the value as people read it, only where that differs from how it's counted
     */
    @Schema(name = "AdminDimensionData")
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record Item(
            String key,
            @Schema(description = "The key as people read it.")
            String humanKey,
            @Schema(description = "A whole number, or a version for `software_versions`.")
            String value,
            @Schema(description = "`bytes`, only for `space_usage`.")
            @JsonInclude(JsonInclude.Include.NON_NULL)
            @Nullable String unit,
            @Schema(description = "Only for `space_usage` and `software_versions`.")
            @JsonInclude(JsonInclude.Include.NON_NULL)
            @Nullable String humanValue) {

        static Item count(String key, String humanKey, long value) {
            return new Item(key, humanKey, Long.toString(value), null, null);
        }

        static Item bytes(String key, String humanKey, long value) {
            return new Item(key, humanKey, Long.toString(value), HumanSize.UNIT, HumanSize.of(value));
        }

        static Item version(String key, String humanKey, String version) {
            return new Item(key, humanKey, version, null, version);
        }
    }
}
