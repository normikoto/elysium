package dev.biribiri.elysium.jobs;

import com.github.kagkarlsson.scheduler.task.Execution;
import com.github.kagkarlsson.scheduler.task.ExecutionComplete;
import com.github.kagkarlsson.scheduler.task.ExecutionOperations;
import com.github.kagkarlsson.scheduler.task.FailureHandler;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.event.Level;
import org.slf4j.spi.LoggingEventBuilder;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Decides what happens to a job that failed. It retries temporary failures with increasing delays, and then parks the job.
 *
 * <p>Parking keeps the job in the queue, set to run far in the future, so that admins can see why it failed and retry or
 * delete it. The library's own limit on retries would remove the job instead. When its time comes with nobody having
 * touched it, {@link #parkingExpired} is true and it's dropped without running.
 *
 * <p>Delays come from the job's age and not from its failure count, which doesn't last: the library resets it whenever a
 * job is rescheduled without failing, as a job is when its server is backing off. A delay equal to the age doubles the gap
 * after each try.
 *
 * <p>Each failure is logged here, with the job's data, which only holds IDs, so that an admin can tell which server or
 * activity it was about. The scheduler's own log of failures only names the task, and is turned down to debug.
 */
final class RetryPolicy<T extends QueuedJob> implements FailureHandler<T> {

    static final Duration GIVE_UP_AFTER = Duration.ofDays(3);
    static final Duration PARKED_FOR = Duration.ofDays(30);

    /**
     * How long a job can last without an admin retrying it, which is failing until it's given up on and then being parked.
     */
    static final Duration LONGEST_LIFE = GIVE_UP_AFTER.plus(PARKED_FOR);

    private static final Logger log = LoggerFactory.getLogger(RetryPolicy.class);
    private static final Duration MIN_DELAY = Duration.ofMinutes(1);
    private static final Duration MAX_DELAY = Duration.ofHours(6);
    private static final int MAX_CAUSES = 4;

    @Override
    public void onFailure(ExecutionComplete complete, ExecutionOperations<T> operations) {
        var execution = complete.getExecution();
        var job = (QueuedJob) execution.taskInstance.getData();
        var now = complete.getTimeDone();
        var cause = complete.getCause().orElse(null);
        var name = execution.taskInstance.getTaskName();
        if (cause instanceof PermanentJobFailure || job.isOverdue(now)) {
            failureLog(Level.WARN, cause)
                    .log("Giving up on {} {}: {}. It stays in the queue for {} days so that an admin can look at it",
                            name, job, reason(cause), PARKED_FOR.toDays());
            operations.reschedule(complete, now.plus(PARKED_FOR), afterFailure(job));
        } else {
            var next = now.plus(jitter(delayFor(job, now)));
            failureLog(Level.INFO, cause).log("{} {} failed, and runs again at {}: {}", name, job, next, reason(cause));
            operations.reschedule(complete, next, afterFailure(job));
        }
    }

    /**
     * Logs an expected failure as one line, since other servers fail all the time and a stack trace for each would bury
     * everything else. Anything else could be a bug, so it's logged as a warning, with its stack trace.
     */
    private static LoggingEventBuilder failureLog(Level level, @Nullable Throwable cause) {
        if (isExpected(cause)) {
            return log.atLevel(level);
        }
        return log.atWarn().setCause(cause);
    }

    static boolean isExpected(@Nullable Throwable cause) {
        return cause == null
                || cause instanceof PermanentJobFailure
                || cause instanceof TemporaryJobFailure
                || cause instanceof IOException
                || cause instanceof UncheckedIOException;
    }

    /**
     * Each exception's message down the chain of causes, so that a failure to reach a server says why, such as a refused
     * connection or a timeout.
     */
    static String reason(@Nullable Throwable cause) {
        if (cause == null) {
            return "no reason given";
        }
        var parts = new ArrayList<String>();
        @Nullable String previous = null;
        for (var e = cause; e != null && parts.size() < MAX_CAUSES; e = e.getCause()) {
            var message = e.getMessage();
            // A wrapper such as UncheckedIOException only repeats its cause, and a cause can repeat its wrapper's message.
            var repeats = e.getCause() != null && (message == null || message.equals(e.getCause().toString()));
            if (repeats || (message != null && message.equals(previous))) {
                continue;
            }
            previous = message;
            var ours = e instanceof PermanentJobFailure || e instanceof TemporaryJobFailure;
            parts.add(ours && message != null ? message
                    : e.getClass().getSimpleName() + (message == null ? "" : ": " + message));
        }
        return String.join(", because of ", parts);
    }

    @SuppressWarnings("unchecked")
    private T afterFailure(QueuedJob job) {
        return (T) job.afterFailure();
    }

    /**
     * Whether this run is a parked job's time running out, and not an admin retrying it. Retries are never this far apart.
     */
    static boolean parkingExpired(Execution execution, Instant now) {
        return execution.consecutiveFailures > 0
                && execution.lastFailure != null
                && !execution.lastFailure.plus(PARKED_FOR).isAfter(now);
    }

    static Duration delayFor(QueuedJob job, Instant now) {
        var age = Duration.between(job.queuedAt(), now);
        if (age.compareTo(MIN_DELAY) < 0) {
            return MIN_DELAY;
        }
        return age.compareTo(MAX_DELAY) > 0 ? MAX_DELAY : age;
    }

    /**
     * Spreads out jobs that failed together, so that they don't all try again at the same moment.
     */
    private static Duration jitter(Duration delay) {
        return delay.plusMillis(ThreadLocalRandom.current().nextLong(delay.toMillis() / 5 + 1));
    }
}
