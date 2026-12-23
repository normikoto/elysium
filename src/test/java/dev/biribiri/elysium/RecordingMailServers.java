package dev.biribiri.elysium;

import dev.biribiri.elysium.moderation.MailServers;
import dev.biribiri.elysium.moderation.MailServersUnknownException;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Stands in for DNS, so that tests don't depend on it. A domain has no MX records until a test gives it some.
 */
public class RecordingMailServers implements MailServers {

    private final Map<String, List<String>> servers = new ConcurrentHashMap<>();
    private volatile boolean failing;

    @Override
    public List<String> of(String domain) {
        if (failing) {
            throw new MailServersUnknownException("Failing for a test", new IllegalStateException());
        }
        return servers.getOrDefault(domain, List.of());
    }

    public void set(String domain, String... hosts) {
        servers.put(domain, List.of(hosts));
    }

    public void setFailing(boolean failing) {
        this.failing = failing;
    }
}
