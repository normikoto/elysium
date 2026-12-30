package dev.biribiri.elysium.backup;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * @param interval  how long after starting a backup an account can start another
 * @param retention how long a finished backup can be downloaded
 */
@ConfigurationProperties("elysium.backups")
public record BackupProperties(@DefaultValue("P7D") Duration interval, @DefaultValue("P7D") Duration retention) {

    public BackupProperties {
        if (interval.isNegative()) {
            throw new IllegalArgumentException("elysium.backups.interval can't be negative");
        }
        if (retention.isNegative() || retention.isZero()) {
            throw new IllegalArgumentException("elysium.backups.retention must be positive");
        }
    }
}
