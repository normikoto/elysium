package dev.biribiri.elysium.moderation;

import dev.biribiri.elysium.moderation.EmailBlocks.Verdict;
import dev.biribiri.elysium.moderation.internal.CanonicalEmailBlockRepository;
import dev.biribiri.elysium.moderation.internal.EmailDomainBlockRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class EmailBlocksTests {

    private final EmailDomainBlockRepository domains = mock(EmailDomainBlockRepository.class);
    private final CanonicalEmailBlockRepository addresses = mock(CanonicalEmailBlockRepository.class);
    private final MailServers mailServers = mock(MailServers.class);
    private final EmailBlocks blocks = new EmailBlocks(domains, addresses, mailServers);
    private final Map<String, EmailDomainBlock> blocked = new HashMap<>();

    @BeforeEach
    void setUp() {
        when(domains.any()).thenAnswer(_ -> !blocked.isEmpty());
        when(domains.findByDomains(anyCollection())).thenAnswer(call -> call.<Collection<String>>getArgument(0).stream()
                .filter(blocked::containsKey).map(blocked::get).toList());
        when(addresses.findByHash(any())).thenReturn(Optional.empty());
        when(mailServers.of(any())).thenReturn(List.of());
    }

    @Test
    void aBlockCoversItsSubdomainsButNotOtherDomains() {
        block("mail.example", false);

        assertThat(blocks.check("a@mail.example")).isEqualTo(Verdict.PROVIDER_BLOCKED);
        assertThat(blocks.check("a@SUB.mail.example.")).isEqualTo(Verdict.PROVIDER_BLOCKED);
        assertThat(blocks.check("a@notmail.example")).isEqualTo(Verdict.ALLOWED);
    }

    @Test
    void aBlockCoversDomainsThatItsServersReceiveEmailFor() {
        block("mail.example", false);
        when(mailServers.of("throwaway.example")).thenReturn(List.of("mx.other.example.", "MX1.mail.example."));
        when(mailServers.of("nomail.example")).thenReturn(List.of("."));

        assertThat(blocks.check("a@throwaway.example")).isEqualTo(Verdict.PROVIDER_BLOCKED);
        assertThat(blocks.check("a@nomail.example")).isEqualTo(Verdict.ALLOWED);
    }

    @Test
    void theStrictestBlockApplies() {
        block("mail.example", true);
        assertThat(blocks.check("a@bad.mail.example")).isEqualTo(Verdict.NEEDS_APPROVAL);

        block("bad.mail.example", false);
        assertThat(blocks.check("a@bad.mail.example")).isEqualTo(Verdict.PROVIDER_BLOCKED);

        block("mx.example", false);
        when(mailServers.of("mail.example")).thenReturn(List.of("mx.example."));
        assertThat(blocks.check("a@mail.example")).as("its server is blocked").isEqualTo(Verdict.PROVIDER_BLOCKED);
    }

    @Test
    void dnsIsOnlyAskedWhenItCouldMatter() {
        assertThat(blocks.check("a@mail.example")).isEqualTo(Verdict.ALLOWED);
        block("mail.example", false);
        blocks.check("a@mail.example");

        verify(mailServers, never()).of(anyString());
    }

    @Test
    void anAddressIsntAllowedWhileDnsDoesntAnswer() {
        block("mail.example", false);
        when(mailServers.of("slow.example"))
                .thenThrow(new MailServersUnknownException("Failing for a test", new IllegalStateException()));

        assertThatThrownBy(() -> blocks.check("a@slow.example")).isInstanceOf(MailServersUnknownException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"a@192.0.2.1", "a@under_score.example", "a@fa\u00df.example"})
    void aDomainThatCantBeReadIsBlockedOnceAnyIs(String email) {
        assertThat(blocks.check(email)).isEqualTo(Verdict.ALLOWED);

        block("mail.example", false);
        assertThat(blocks.check(email)).isEqualTo(Verdict.PROVIDER_BLOCKED);
    }

    @Test
    void aBlockedAddressCoversItsVariants() {
        var hash = CanonicalEmail.hash("alice@mail.example").orElseThrow();
        when(addresses.findByHash(hash))
                .thenReturn(Optional.of(new CanonicalEmailBlock(UUID.randomUUID(), hash, null, Instant.now())));

        assertThat(blocks.check("A.lice+2@mail.example")).isEqualTo(Verdict.ADDRESS_BLOCKED);
        assertThat(blocks.check("bob@mail.example")).isEqualTo(Verdict.ALLOWED);
    }

    private void block(String domain, boolean allowWithApproval) {
        blocked.put(domain, new EmailDomainBlock(UUID.randomUUID(), domain, allowWithApproval, Instant.now()));
    }
}
