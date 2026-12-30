package dev.biribiri.elysium.backup.internal;

import com.github.kagkarlsson.scheduler.task.Task;
import com.github.kagkarlsson.scheduler.task.helper.Tasks;
import com.github.kagkarlsson.scheduler.task.schedule.FixedDelay;
import dev.biribiri.elysium.backup.Backups;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;

/**
 * Removes old backups. It's a recurring job, so only one node runs it at a time.
 */
@Configuration(proxyBeanMethods = false)
class BackupCleanupTask {

    @Bean
    Task<Void> backupCleanup(Backups backups) {
        return Tasks.recurring("backup-cleanup", FixedDelay.of(Duration.ofHours(1)))
                .execute((instance, context) -> {
                    try {
                        backups.cleanUp();
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    }
                });
    }
}
