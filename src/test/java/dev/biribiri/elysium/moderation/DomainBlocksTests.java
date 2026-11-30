package dev.biribiri.elysium.moderation;

import dev.biribiri.elysium.actor.Actor;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.actor.InstanceProperties;
import dev.biribiri.elysium.moderation.internal.DomainBlockRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.context.ApplicationEventPublisher;

import java.net.URI;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DomainBlocksTests {

    @ParameterizedTest
    @CsvSource({
            "https://self.example, self.example",
            "https://SELF.example, self.example",
            "https://self.example., self.example",
            "https://self.example., SELF.example.",
            "https://sub.self.example., self.example"
    })
    void refusesToBlockThisServer(String baseUrl, String domain) {
        assertThatThrownBy(() -> blocksOn(baseUrl).create(domain, null))
                .isInstanceOf(InvalidDomainBlockException.class)
                .hasMessageContaining("itself");
    }

    @Test
    void allowsASubdomainOfThisServerWhenItsUrlEndsInADot() {
        var block = blocksOn("https://self.example.").create("sub.self.example", null);

        assertThat(block.domain()).isEqualTo("sub.self.example");
    }

    @Test
    void allowsBlocksOnAServerAtAnIpAddress() {
        var block = blocksOn("http://192.0.2.1").create("spam.example", null);

        assertThat(block.domain()).isEqualTo("spam.example");
    }

    @Test
    void aSuspensionOfAnActorsAddressDomainCoversTheActor() {
        var repository = mock(DomainBlockRepository.class);
        when(repository.findBlocked(any())).thenAnswer(call -> suspended(call.getArgument(0)));
        var actors = mock(ActorService.class);
        var covered = actor("social.example:8443", "bob@Handles.example");
        var notCovered = actor("social.example", "carol@social.example");
        when(actors.findByUri(covered.uri())).thenReturn(Optional.of(covered));
        when(actors.findByUri(notCovered.uri())).thenReturn(Optional.of(notCovered));
        var blocks = new DomainBlocks(repository, new InstanceProperties(URI.create("https://self.example")),
                mock(ApplicationEventPublisher.class), actors);

        assertThat(blocks.isBlocked(covered)).isTrue();
        assertThat(blocks.isActorBlocked(covered.uri())).isTrue();
        assertThat(blocks.isBlocked(notCovered)).isFalse();
        assertThat(blocks.isActorBlocked(notCovered.uri())).isFalse();
        assertThat(blocks.isActorBlocked(URI.create("https://social.example/users/unknown"))).isFalse();
        assertThat(blocks.blockedAmong(List.of(covered, notCovered))).containsExactly(covered.id());
    }

    /**
     * What the repository finds when only {@code handles.example} is suspended, given every suffix of each domain.
     */
    private static Set<String> suspended(Collection<String> suffixes) {
        return suffixes.stream().filter("handles.example"::equals).collect(Collectors.toSet());
    }

    private static Actor actor(String domain, String webfinger) {
        var uri = URI.create("https://" + domain + "/users/" + UUID.randomUUID());
        var now = Instant.now();
        return new Actor(UUID.randomUUID(), uri, "u", domain, URI.create(uri + "/inbox"), null, null, null, now, now, null,
                null, webfinger);
    }

    private static DomainBlocks blocksOn(String baseUrl) {
        var repository = mock(DomainBlockRepository.class);
        when(repository.insert(any())).thenReturn(true);
        return new DomainBlocks(repository, new InstanceProperties(URI.create(baseUrl)),
                mock(ApplicationEventPublisher.class), mock(ActorService.class));
    }
}
