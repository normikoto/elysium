package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.actor.DayRange;
import dev.biribiri.elysium.actor.ServerAccounts;
import dev.biribiri.elysium.text.Hashtags;
import org.jspecify.annotations.Nullable;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Reads what the admin API's metrics take, from JSON, or from a form that writes nested parameters as
 * {@code tag_uses[id]}. Each metric only reads what it needs, so that a parameter it ignores can't be refused.
 */
record MetricsParameters(Map<String, Object> body) {

    static final int MAX_LIMIT = 100;
    static final int MAX_YEARS = 2;

    private static final int FIRST_YEAR = 1970;
    private static final int LAST_YEAR = 9999;

    /**
     * @return the metrics asked for, which can be ones that don't exist, or none if that's missing
     */
    List<String> keys() {
        var keys = body.containsKey("keys") ? body.get("keys") : body.get("keys[]");
        return switch (keys) {
            case null -> List.of();
            case String key -> key.isEmpty() ? List.of() : List.of(key);
            case List<?> list when list.stream().allMatch(String.class::isInstance) ->
                    list.stream().map(String.class::cast).toList();
            default -> throw invalid("keys must be a list of strings");
        };
    }

    /**
     * The days from {@code start_at} to {@code end_at}, or only the last {@value MAX_YEARS} years of them, as on Mastodon.
     */
    DayRange range() {
        return range(date("end_at").minusYears(MAX_YEARS));
    }

    /**
     * @param earliest where to start if {@code start_at} is before it
     */
    DayRange range(LocalDate earliest) {
        var start = date("start_at");
        var end = date("end_at");
        if (end.isBefore(start)) {
            throw invalid("end_at can't be before start_at");
        }
        return new DayRange(start.isBefore(earliest) ? earliest : start, end);
    }

    /**
     * The date as it's written, whatever its time or offset, which is what Mastodon counts by.
     */
    LocalDate date(String name) {
        var value = RequestParameters.string(body, name);
        if (value == null) {
            throw invalid(name + " can't be blank");
        }
        LocalDate date;
        try {
            date = value.length() == 10
                    ? LocalDate.parse(value) : DateTimeFormatter.ISO_DATE_TIME.parse(value, LocalDate::from);
        } catch (DateTimeException e) {
            throw invalid(name + " must be a date");
        }
        if (date.getYear() < FIRST_YEAR || date.getYear() > LAST_YEAR) {
            throw invalid(name + " must be from " + FIRST_YEAR + " to " + LAST_YEAR);
        }
        return date;
    }

    int limit() {
        var limit = body.get("limit");
        return Math.clamp(RequestParameters.number("limit", limit == null ? null : limit.toString(), MAX_LIMIT), 1, MAX_LIMIT);
    }

    /**
     * @param metric the metric that the tag is for
     * @return its normalized name, which is what identifies it here
     * @throws RecordNotFoundException if it can't be a tag's name
     */
    String tag(String metric) {
        return Hashtags.parse(required(metric, "id")).orElseThrow(RecordNotFoundException::new);
    }

    /**
     * @param metric the metric that the server is for
     */
    ServerAccounts server(String metric) {
        return new ServerAccounts(required(metric, "domain").strip().toLowerCase(Locale.ROOT),
                RequestParameters.flag(nested(metric, "include_subdomains"), "include_subdomains"));
    }

    private String required(String metric, String name) {
        var value = RequestParameters.string(nested(metric, name), name);
        if (value == null || value.isBlank()) {
            throw invalid(metric + "[" + name + "] can't be blank");
        }
        return value;
    }

    private Map<String, @Nullable Object> nested(String metric, String name) {
        return switch (body.get(metric)) {
            case null -> {
                var value = body.get(metric + "[" + name + "]");
                yield value == null ? Map.of() : Map.of(name, value);
            }
            case Map<?, ?> parameters -> {
                var value = parameters.get(name);
                yield value == null ? Map.of() : Map.of(name, value);
            }
            default -> throw invalid(metric + " must have parameters");
        };
    }

    private static InvalidRequestException invalid(String reason) {
        return new InvalidRequestException("Validation failed: " + reason);
    }
}
