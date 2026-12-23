package dev.biribiri.elysium;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith(OutputCaptureExtension.class)
class SystemdReadinessTests {

    private static final String SOCKET = "/run/systemd/notify";

    private final Logger logger = (Logger) LoggerFactory.getLogger(SystemdReadiness.class);

    // Running a command, as CommandRunnerTests does, leaves the root logger at ERROR for the rest of the JVM.
    @BeforeEach
    void logWarnings() {
        logger.setLevel(Level.WARN);
    }

    @AfterEach
    void restoreLevel() {
        logger.setLevel(null);
    }

    @Test
    void notifiesWhenSystemdIsWaiting(@TempDir Path directory, CapturedOutput output) {
        var notified = directory.resolve("notified");

        new SystemdReadiness(SOCKET, List.of("touch", notified.toString())).notifyReady();

        assertThat(notified).exists();
        assertThat(output).doesNotContain("Couldn't tell systemd");
    }

    @Test
    void doesNothingOutsideSystemd(@TempDir Path directory) {
        var notified = directory.resolve("notified");

        new SystemdReadiness(null, List.of("touch", notified.toString())).notifyReady();

        assertThat(notified).doesNotExist();
    }

    @Test
    void keepsRunningWithoutSystemdNotify(CapturedOutput output) {
        new SystemdReadiness(SOCKET, List.of("no-such-systemd-notify")).notifyReady();

        assertThat(output).contains("Couldn't tell systemd that the server is ready");
    }

    @Test
    void logsWhySystemdNotifyFailed(CapturedOutput output) {
        new SystemdReadiness(SOCKET, List.of("sh", "-c", "echo no socket >&2; exit 3")).notifyReady();

        assertThat(output).contains("exited with status 3: no socket");
    }
}
