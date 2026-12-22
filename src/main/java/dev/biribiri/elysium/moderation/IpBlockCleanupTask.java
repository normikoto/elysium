package dev.biribiri.elysium.moderation;

import com.github.kagkarlsson.scheduler.task.Task;
import com.github.kagkarlsson.scheduler.task.helper.Tasks;
import com.github.kagkarlsson.scheduler.task.schedule.FixedDelay;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

/**
 * Removes expired IP blocks, so that addresses, which can belong to a person, aren't kept for longer than an admin asked.
 */
@Configuration(proxyBeanMethods = false)
class IpBlockCleanupTask {

    static final String NAME = "ip-block-cleanup";

    @Bean
    Task<Void> ipBlockCleanup(IpBlocks blocks) {
        return Tasks.recurring(NAME, FixedDelay.of(Duration.ofHours(1)))
                .execute((instance, context) -> blocks.removeExpired());
    }
}
