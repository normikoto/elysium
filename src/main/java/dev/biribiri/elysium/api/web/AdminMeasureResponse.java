package dev.biribiri.elysium.api.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import dev.biribiri.elysium.actor.DailyCounts;
import dev.biribiri.elysium.actor.DayRange;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

import java.util.List;

/**
 * Mastodon's Admin::Measure entity, which counts something for each day.
 */
@Schema(name = "AdminMeasure", description = "Mastodon's Admin::Measure entity. Counts are strings.")
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
record AdminMeasureResponse(
        @Schema(description = "The key that was asked for.")
        String key,
        @Schema(description = "`bytes` for `instance_media_attachments`, and otherwise null.")
        @Nullable String unit,
        @Schema(description = """
                The total for the range, or for all time for `instance_*`. It can be less than the sum of the days, since \
                an account or server that counts on several days only counts once.""")
        String total,
        @Schema(description = "Only for `instance_media_attachments`.")
        @JsonInclude(JsonInclude.Include.NON_NULL)
        @Nullable String humanValue,
        @Schema(description = "The total for the range of the same length just before. Left out for `instance_*`.")
        @JsonInclude(JsonInclude.Include.NON_NULL)
        @Nullable String previousTotal,
        @Schema(description = "Each day in the range, oldest first.")
        List<Day> data) {

    static AdminMeasureResponse compared(String key, DailyCounts counts, DailyCounts previous, DayRange range) {
        return new AdminMeasureResponse(key, null, Long.toString(counts.total()), null, Long.toString(previous.total()),
                days(counts, range));
    }

    static AdminMeasureResponse allTime(String key, DailyCounts counts, DayRange range) {
        return new AdminMeasureResponse(key, null, Long.toString(counts.total()), null, null, days(counts, range));
    }

    static AdminMeasureResponse bytes(String key, DailyCounts counts, DayRange range) {
        return new AdminMeasureResponse(key, HumanSize.UNIT, Long.toString(counts.total()), HumanSize.of(counts.total()),
                null, days(counts, range));
    }

    private static List<Day> days(DailyCounts counts, DayRange range) {
        return range.days().stream()
                .map(day -> new Day(ApiTimestamps.format(day), Long.toString(counts.on(day))))
                .toList();
    }

    @Schema(name = "AdminMeasureData")
    record Day(
            @Schema(description = "Midnight UTC at the start of the day.", example = "2026-01-01T00:00:00Z")
            String date,
            String value) {
    }
}
