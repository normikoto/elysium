package dev.biribiri.elysium.moderation;

import dev.biribiri.elysium.moderation.internal.CanonicalEmailBlockRepository;
import dev.biribiri.elysium.moderation.internal.EmailDomainBlockRepository;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * Decides whether an email address can be used here, from the blocks on providers and on addresses. The {@code auth} module
 * enforces it.
 */
@Service
public class EmailBlocks {

    private final EmailDomainBlockRepository domains;
    private final CanonicalEmailBlockRepository addresses;
    private final MailServers mailServers;

    EmailBlocks(EmailDomainBlockRepository domains, CanonicalEmailBlockRepository addresses, MailServers mailServers) {
        this.domains = domains;
        this.addresses = addresses;
        this.mailServers = mailServers;
    }

    /**
     * Checks an address, its domain, and the servers that receive the domain's email. This can wait for DNS, so it mustn't
     * be called in a transaction.
     *
     * @throws MailServersUnknownException if DNS didn't answer. Allowing the address instead would let someone get past a
     *                                     block with a domain whose DNS is slow on purpose.
     */
    public Verdict check(String email) {
        if (CanonicalEmail.hash(email).flatMap(addresses::findByHash).isPresent()) {
            return Verdict.ADDRESS_BLOCKED;
        }
        // Most servers have no blocks, and shouldn't have sign-ups depend on DNS.
        if (!domains.any()) {
            return Verdict.ALLOWED;
        }
        String domain;
        try {
            domain = DomainName.parse(email.substring(email.lastIndexOf('@') + 1));
        } catch (InvalidDomainBlockException _) {
            // No block could cover it, so it would be a way around them all.
            return Verdict.PROVIDER_BLOCKED;
        }
        var own = check(DomainName.suffixes(domain));
        if (own == Verdict.PROVIDER_BLOCKED) {
            return own;
        }
        var hosts = new ArrayList<String>();
        for (var host : mailServers.of(domain)) {
            DomainName.normalizeHost(host).map(DomainName::suffixes).ifPresent(hosts::addAll);
        }
        var servers = check(hosts);
        return servers == Verdict.ALLOWED ? own : servers;
    }

    private Verdict check(List<String> names) {
        var found = domains.findByDomains(names);
        if (found.isEmpty()) {
            return Verdict.ALLOWED;
        }
        return found.stream().allMatch(EmailDomainBlock::allowWithApproval)
                ? Verdict.NEEDS_APPROVAL
                : Verdict.PROVIDER_BLOCKED;
    }

    /**
     * What an address can be used for.
     */
    public enum Verdict {
        ALLOWED,
        /** A sign-up with it has to wait for an admin, whatever the registration mode. */
        NEEDS_APPROVAL,
        PROVIDER_BLOCKED,
        ADDRESS_BLOCKED
    }
}
