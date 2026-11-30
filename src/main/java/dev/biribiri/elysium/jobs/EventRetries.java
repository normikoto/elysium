package dev.biribiri.elysium.jobs;

import com.github.kagkarlsson.scheduler.task.Task;
import com.github.kagkarlsson.scheduler.task.helper.Tasks;
import com.github.kagkarlsson.scheduler.task.schedule.FixedDelay;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.events.FailedEventPublications;
import org.springframework.modulith.events.ResubmissionOptions;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

/**
 * Tries again for events whose listener failed, or whose node stopped before it finished, in any module, since otherwise
 * what the listener does, such as sending a status to other servers, would never happen. This is a recurring job, rather
 * than Spring Modulith's option to do this at startup, because that would also run in commands, and on every node that
 * starts. This only runs on one node at a time, and never in a command.
 *
 * <p>A listener can end up running twice for an event that's only slow, so listeners have to be safe to repeat.
 */
@Configuration(proxyBeanMethods = false)
public class EventRetries {

    private static final Duration EVERY = Duration.ofMinutes(5);
    private static final Duration RETRY_AFTER = Duration.ofMinutes(5);

    /**
     * Far longer than a listener takes, so one that's still marked as being retried after this was on a node that stopped.
     */
    private static final Duration ABANDONED_AFTER = Duration.ofMinutes(15);

    private final FailedEventPublications publications;
    private final JdbcClient jdbc;

    EventRetries(FailedEventPublications publications, JdbcClient jdbc) {
        this.publications = publications;
        this.jdbc = jdbc;
    }

    @Bean
    Task<Void> eventRetry() {
        return Tasks.recurring("event-retry", FixedDelay.of(EVERY)).execute((instance, context) -> retry());
    }

    /**
     * Tries again now, as the recurring job does.
     */
    public void retry() {
        var now = Instant.now();
        // Only failed publications are retried. One whose node stopped before its listener finished is still marked as
        // published, being handled, or being retried, so it's marked as failed once it's old enough to have been
        // abandoned. One being retried counts from its retry, since its listener started again then.
        jdbc.sql("""
                        UPDATE event_publication SET status = 'FAILED'
                        WHERE completion_date IS NULL
                          AND (status IN ('PUBLISHED', 'PROCESSING') AND publication_date < :publishedBefore
                               OR status = 'RESUBMITTED' AND last_resubmission_date < :resubmittedBefore)
                        """)
                .param("publishedBefore", now.minus(RETRY_AFTER).atOffset(ZoneOffset.UTC))
                .param("resubmittedBefore", now.minus(ABANDONED_AFTER).atOffset(ZoneOffset.UTC))
                .update();
        // The default batch of 100 would take hours to work through a backlog, such as after the database was down.
        publications.resubmit(ResubmissionOptions.defaults().withMinAge(RETRY_AFTER).withBatchSize(Integer.MAX_VALUE));
    }
}
