package dev.biribiri.elysium.content.internal;

import com.github.kagkarlsson.scheduler.task.Task;
import com.github.kagkarlsson.scheduler.task.helper.Tasks;
import com.github.kagkarlsson.scheduler.task.schedule.FixedDelay;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

/**
 * Removes {@code Idempotency-Key}s that no longer count. They're already ignored once they expire, so this only keeps
 * the table from growing.
 */
@Configuration(proxyBeanMethods = false)
class IdempotencyKeyCleanupTask {

    @Bean
    Task<Void> idempotencyKeyCleanupJob(IdempotencyKeyRepository keys) {
        return Tasks.recurring("idempotency-key-cleanup", FixedDelay.of(Duration.ofMinutes(15)))
                .execute((instance, context) -> keys.removeExpired());
    }
}
