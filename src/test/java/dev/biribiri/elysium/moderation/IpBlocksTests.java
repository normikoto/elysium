package dev.biribiri.elysium.moderation;

import dev.biribiri.elysium.moderation.IpBlock.Severity;
import dev.biribiri.elysium.moderation.internal.IpBlockRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataAccessResourceFailureException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class IpBlocksTests {

    private static final Instant START = Instant.parse("2026-01-01T00:00:00Z");

    private final AtomicReference<Instant> now = new AtomicReference<>(START);
    private final IpBlockRepository repository = mock(IpBlockRepository.class);
    private final Clock clock = mock(Clock.class);
    private final IpBlocks blocks =
            new IpBlocks(repository, clock, () -> Duration.between(START, now.get()).toNanos());

    @BeforeEach
    void setTheClock() {
        when(clock.instant()).thenAnswer(_ -> now.get());
    }

    @Test
    void theStrictestBlockOnAnAddressApplies() {
        stored(block("192.0.2.0/24", Severity.SIGN_UP_REQUIRES_APPROVAL, null),
                block("192.0.0.0/16", Severity.NO_ACCESS, null),
                block("192.0.2.1", Severity.SIGN_UP_BLOCK, null),
                block("192.1.2.0/24", Severity.SIGN_UP_BLOCK, null),
                block("2001:db8::/32", Severity.SIGN_UP_BLOCK, null));

        assertThat(blocks.severityFor("192.0.2.1")).contains(Severity.NO_ACCESS);
        assertThat(blocks.severityFor("192.1.2.9")).contains(Severity.SIGN_UP_BLOCK);
        assertThat(blocks.severityFor("2001:db8:1::1")).contains(Severity.SIGN_UP_BLOCK);
        assertThat(blocks.severityFor("198.51.100.1")).isEmpty();
        assertThat(blocks.severityFor("not an address")).isEmpty();
    }

    @Test
    void aBlockStopsWhenItExpires() {
        stored(block("192.0.2.1", Severity.NO_ACCESS, START.plusSeconds(10)),
                block("192.0.2.0/24", Severity.SIGN_UP_BLOCK, null));

        assertThat(blocks.severityFor("192.0.2.1")).contains(Severity.NO_ACCESS);
        now.set(START.plusSeconds(10));
        assertThat(blocks.severityFor("192.0.2.1")).contains(Severity.SIGN_UP_BLOCK);
    }

    @Test
    void blocksAreReadAgainAfterAMinute() {
        stored();
        assertThat(blocks.severityFor("192.0.2.1")).isEmpty();
        stored(block("192.0.2.1", Severity.NO_ACCESS, null));
        assertThat(blocks.severityFor("192.0.2.1")).isEmpty();
        verify(repository, times(1)).findAll();

        now.set(START.plus(IpBlocks.MAX_AGE));

        assertThat(blocks.severityFor("192.0.2.1")).contains(Severity.NO_ACCESS);
    }

    @Test
    void aChangeShowsEvenIfTheOldBlocksWereBeingRead() throws Exception {
        var old = block("192.0.2.1", Severity.NO_ACCESS, null);
        var reading = new CountDownLatch(1);
        var finishReading = new CountDownLatch(1);
        when(repository.findAll()).thenAnswer(_ -> {
            reading.countDown();
            finishReading.await();
            return List.of(old);
        }).thenReturn(List.of());

        var reader = Thread.ofVirtual().start(() -> blocks.severityFor("192.0.2.1"));
        reading.await();
        var remover = Thread.ofVirtual().start(() -> blocks.delete(old.id()));
        // Long enough for a removal that doesn't wait for the read to end before it does.
        remover.join(Duration.ofMillis(200));
        finishReading.countDown();
        reader.join();
        remover.join();

        assertThat(blocks.severityFor("192.0.2.1")).isEmpty();
    }

    @Test
    void theLastBlocksStayInUseWhileTheDatabaseIsDown() {
        stored(block("192.0.2.1", Severity.NO_ACCESS, null));
        assertThat(blocks.severityFor("192.0.2.1")).contains(Severity.NO_ACCESS);

        when(repository.findAll()).thenThrow(new DataAccessResourceFailureException("down"));
        now.set(START.plus(IpBlocks.MAX_AGE));

        assertThat(blocks.severityFor("192.0.2.1")).contains(Severity.NO_ACCESS);
        assertThat(blocks.severityFor("192.0.2.2")).isEmpty();
        // Once for each time they were read, rather than for each request.
        verify(repository, times(2)).findAll();
    }

    @Test
    void nobodyIsRefusedIfTheBlocksWereNeverRead() {
        when(repository.findAll()).thenThrow(new DataAccessResourceFailureException("down"));

        assertThat(blocks.severityFor("192.0.2.1")).isEmpty();
    }

    private void stored(IpBlock... stored) {
        when(repository.findAll()).thenReturn(List.of(stored));
    }

    private static IpBlock block(String range, Severity severity, @Nullable Instant expiresAt) {
        return new IpBlock(UUID.randomUUID(), IpRange.parse(range), severity, "", START, expiresAt);
    }
}
