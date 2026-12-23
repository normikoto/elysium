package dev.biribiri.elysium.moderation.internal;

import dev.biribiri.elysium.moderation.MailServers;
import dev.biribiri.elysium.moderation.MailServersUnknownException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import javax.naming.Context;
import javax.naming.NameNotFoundException;
import javax.naming.NamingException;
import javax.naming.directory.InitialDirContext;
import java.util.ArrayList;
import java.util.Hashtable;
import java.util.List;

/**
 * Asks the system's DNS servers for MX records, with the JDK's own client.
 */
@Component
class DnsMailServers implements MailServers {

    private static final String MX = "MX";

    private final String servers;

    @Autowired
    DnsMailServers() {
        // Without a host, it's the system's servers.
        this("dns:");
    }

    /**
     * @param servers the URL of the DNS server to ask
     */
    DnsMailServers(String servers) {
        this.servers = servers;
    }

    // The factory and URL are fixed, the domain has only letters, digits, hyphens, and dots, and the DNS provider reads MX
    // records as strings, without deserializing anything.
    @SuppressWarnings("BanJNDI")
    @Override
    public List<String> of(String domain) {
        try {
            var context = new InitialDirContext(environment());
            try {
                var hosts = new ArrayList<String>();
                var records = context.getAttributes(domain, new String[]{MX}).get(MX);
                for (var i = 0; records != null && i < records.size(); i++) {
                    // A record is a preference and a host, such as "10 mail.example.com.".
                    var record = String.valueOf(records.get(i));
                    hosts.add(record.substring(record.indexOf(' ') + 1));
                }
                return hosts;
            } finally {
                context.close();
            }
        } catch (NameNotFoundException _) {
            return List.of();
        } catch (NamingException e) {
            throw new MailServersUnknownException("Couldn't look up the mail servers of " + domain, e);
        }
    }

    // JNDI only takes a Hashtable.
    @SuppressWarnings("JdkObsolete")
    private Hashtable<String, String> environment() {
        var environment = new Hashtable<String, String>();
        environment.put(Context.INITIAL_CONTEXT_FACTORY, "com.sun.jndi.dns.DnsContextFactory");
        environment.put(Context.PROVIDER_URL, servers);
        // Someone is waiting for the sign-up page. The second try waits twice as long, so this is 6 seconds a server.
        environment.put("com.sun.jndi.dns.timeout.initial", "2000");
        environment.put("com.sun.jndi.dns.timeout.retries", "2");
        return environment;
    }
}
