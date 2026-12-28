package dev.biribiri.elysium.api.web;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.function.Supplier;

/**
 * Keeps the admin API's metrics for a few minutes, as Mastodon does. A dashboard asks for many at once, and again each time
 * it's opened, and some of them read every status in the range.
 */
@Component
class MetricsCache {

    private static final Duration KEPT_FOR = Duration.ofMinutes(5);
    private static final int MAX_ENTRIES = 500;

    private final Cache<List<Object>, AdminDimensionResponse> dimensions = cache();
    private final Cache<List<Object>, AdminMeasureResponse> measures = cache();
    private final Cache<List<Object>, List<AdminCohortResponse>> cohorts = cache();

    /**
     * @param request the metric and everything that its result depends on
     */
    AdminDimensionResponse dimension(List<Object> request, Supplier<AdminDimensionResponse> count) {
        return dimensions.get(request, _ -> count.get());
    }

    AdminMeasureResponse measure(List<Object> request, Supplier<AdminMeasureResponse> count) {
        return measures.get(request, _ -> count.get());
    }

    List<AdminCohortResponse> cohorts(List<Object> request, Supplier<List<AdminCohortResponse>> count) {
        return cohorts.get(request, _ -> count.get());
    }

    void clear() {
        dimensions.invalidateAll();
        measures.invalidateAll();
        cohorts.invalidateAll();
    }

    private static <T> Cache<List<Object>, T> cache() {
        return Caffeine.newBuilder().expireAfterWrite(KEPT_FOR).maximumSize(MAX_ENTRIES).build();
    }
}
