package dev.biribiri.elysium.graph.internal;

import com.github.kagkarlsson.scheduler.task.Task;
import com.github.kagkarlsson.scheduler.task.helper.Tasks;
import com.github.kagkarlsson.scheduler.task.schedule.FixedDelay;
import dev.biribiri.elysium.graph.BlockService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

/**
 * Lifts expired blocks, so that other servers are sent their {@code Undo}s. Every query already ignores an expired block,
 * so a late run only delays those. It's a recurring job, so only one node runs it at a time.
 */
@Configuration(proxyBeanMethods = false)
class BlockExpiryTask {

    @Bean
    Task<Void> blockExpiry(BlockService blocks) {
        return Tasks.recurring("block-expiry", FixedDelay.of(Duration.ofMinutes(1)))
                .execute((instance, context) -> blocks.removeExpired());
    }
}
