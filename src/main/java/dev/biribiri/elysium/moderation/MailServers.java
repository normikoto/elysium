package dev.biribiri.elysium.moderation;

import java.util.List;

/**
 * Finds the servers that receive a domain's email.
 */
public interface MailServers {

    /**
     * @param domain a domain in the form that {@link DomainName#parse} returns
     * @return the hosts in its MX records, which is empty if it has none or doesn't exist
     * @throws MailServersUnknownException if DNS didn't answer
     */
    List<String> of(String domain);
}
