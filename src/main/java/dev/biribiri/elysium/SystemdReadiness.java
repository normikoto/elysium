package dev.biribiri.elysium;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Tells systemd once the server can handle requests, for a unit with {@code Type=notify}. It does nothing when systemd
 * isn't waiting to hear that. If systemd can't be told, it logs a warning and the server keeps running, but systemd
 * may still count it as starting.
 *
 * <p>This isn't a bean, because commands start Spring too, and one of them being ready doesn't mean the server is.
 */
final class SystemdReadiness implements ApplicationListener<ApplicationReadyEvent> {

    private static final Logger log = LoggerFactory.getLogger(SystemdReadiness.class);

    private static final int TIMEOUT_SECONDS = 10;

    // elysium.service sets no limit on starting, so without this, nothing explains why systemctl start never returns.
    private static final String FAILURE = "Couldn't tell systemd that the server is ready, so systemctl may keep "
            + "waiting for it to start: ";

    private final @Nullable String notifySocket;
    private final List<String> notifyCommand;

    SystemdReadiness() {
        // Java can't send to systemd's socket itself, since it doesn't support datagrams over Unix sockets.
        this(System.getenv("NOTIFY_SOCKET"), List.of("systemd-notify", "--ready"));
    }

    SystemdReadiness(@Nullable String notifySocket, List<String> notifyCommand) {
        this.notifySocket = notifySocket;
        this.notifyCommand = notifyCommand;
    }

    @Override
    public void onApplicationEvent(ApplicationReadyEvent event) {
        notifyReady();
    }

    void notifyReady() {
        if (notifySocket == null || notifySocket.isEmpty()) {
            return;
        }
        try {
            var process = new ProcessBuilder(notifyCommand).redirectErrorStream(true).start();
            if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                log.warn(FAILURE + "systemd-notify took too long");
            } else if (process.exitValue() != 0) {
                var output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
                log.warn(FAILURE + "systemd-notify exited with status {}: {}", process.exitValue(), output);
            }
        } catch (IOException e) {
            log.warn(FAILURE + "{}", e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn(FAILURE + "interrupted while running systemd-notify");
        }
    }
}
