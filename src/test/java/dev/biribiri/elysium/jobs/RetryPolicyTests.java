package dev.biribiri.elysium.jobs;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.ConnectException;
import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class RetryPolicyTests {

    private static final Instant NOW = Instant.parse("2026-01-10T00:00:00Z");

    @ParameterizedTest
    @CsvSource({"PT0S,PT1M", "PT59S,PT1M", "PT2M,PT2M", "PT1H,PT1H", "PT6H,PT6H", "PT7H,PT6H", "P2D,PT6H"})
    void delaysGrowWithAgeWithinLimits(Duration age, Duration delay) {
        assertThat(RetryPolicy.delayFor(jobAged(age), NOW)).isEqualTo(delay);
    }

    @Test
    void givesUpAfterThreeDays() {
        assertThat(jobAged(Duration.ofDays(3).minusSeconds(1)).isOverdue(NOW)).isFalse();
        assertThat(jobAged(Duration.ofDays(3)).isOverdue(NOW)).isTrue();
    }

    @Test
    void aLongOutageStillTriesARetryBeforeTheLimit() {
        // Doubling gaps, capped at the longest delay, take about a day to reach it, and then keep trying.
        var tries = 0;
        var age = Duration.ZERO;
        while (!jobAged(age).isOverdue(NOW)) {
            age = age.plus(RetryPolicy.delayFor(jobAged(age), NOW));
            tries++;
        }
        assertThat(tries).isBetween(15, 25);
    }

    @Test
    void jobIdsAreStableAndSeparateTheirParts() {
        assertThat(Jobs.instanceId("a", "b")).isEqualTo(Jobs.instanceId("a", "b"));
        assertThat(Jobs.instanceId("a", "bc")).isNotEqualTo(Jobs.instanceId("ab", "c"));
        assertThat(Jobs.instanceId("x".repeat(100_000))).hasSize(64);
    }

    @Test
    void aReasonFollowsItsCausesAndSkipsWrappersThatRepeatThem() {
        var refused = new UncheckedIOException(new ConnectException("Connection refused"));
        assertThat(RetryPolicy.reason(refused)).isEqualTo("ConnectException: Connection refused");
        assertThat(RetryPolicy.reason(new TemporaryJobFailure("The inbox answered with a 503")))
                .isEqualTo("The inbox answered with a 503");
        assertThat(RetryPolicy.reason(new PermanentJobFailure("The inbox URL isn't allowed", new IOException("private"))))
                .isEqualTo("The inbox URL isn't allowed, because of IOException: private");
        assertThat(RetryPolicy.reason(new TemporaryJobFailure("Timed out", new IOException("Timed out"))))
                .isEqualTo("Timed out");
    }

    @Test
    void onlyFailuresThatOtherServersCauseAreExpected() {
        assertThat(RetryPolicy.isExpected(new TemporaryJobFailure("down"))).isTrue();
        assertThat(RetryPolicy.isExpected(new PermanentJobFailure("gone"))).isTrue();
        assertThat(RetryPolicy.isExpected(new UncheckedIOException(new IOException("reset")))).isTrue();
        assertThat(RetryPolicy.isExpected(new IllegalStateException("bug"))).isFalse();
        assertThat(RetryPolicy.isExpected(new NullPointerException())).isFalse();
    }

    private static QueuedJob jobAged(Duration age) {
        return () -> NOW.minus(age);
    }
}
