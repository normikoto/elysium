package dev.biribiri.elysium.translation;

import dev.biribiri.elysium.translation.internal.TranslationProvider;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

class TranslatorTests {

    private static final UUID ALICE = UUID.randomUUID();
    private static final UUID BOB = UUID.randomUUID();

    private final AtomicLong nanos = new AtomicLong();
    private final FakeProvider provider = new FakeProvider();
    private final Translator translator = new Translator(provider, true, nanos::get);

    /**
     * Puts the target in front of each text.
     */
    private static final class FakeProvider implements TranslationProvider {

        private final List<List<String>> requests = new CopyOnWriteArrayList<>();
        private volatile boolean failing;
        private volatile Map<String, List<String>> languages = Map.of("en", List.of("fr"), "fr", List.of("en"));
        private volatile @Nullable CountDownLatch hold;

        @Override
        public String name() {
            return "Fake";
        }

        @Override
        public Map<String, List<String>> languages() throws IOException {
            await();
            return languages;
        }

        @Override
        public Result translate(List<String> html, @Nullable String source, String target) throws IOException {
            requests.add(html);
            await();
            return new Result(html.stream().map(text -> target + " " + text).toList(), source == null ? "EN" : source);
        }

        private void await() throws IOException {
            var latch = hold;
            try {
                if (latch != null && !latch.await(10, TimeUnit.SECONDS)) {
                    throw new IOException("Never let go");
                }
            } catch (InterruptedException e) {
                throw new IOException(e);
            }
            if (failing) {
                throw new IOException("Failing");
            }
        }

        @Override
        public void close() {
        }
    }

    private MachineTranslation translate(UUID account, String html) {
        return translator.translate(account, html, List.of(), "en", "fr");
    }

    @Test
    void translatesEverythingInOneRequest() {
        var translation = translator.translate(ALICE, "<p>Hello</p>", List.of("", "Yes & no", "Two\nlines"), null, "fr-CA");

        assertThat(translation).isEqualTo(new MachineTranslation(
                "fr <p>Hello</p>", List.of("", "fr Yes & no", "fr Two\nlines"), "en", "fr", "Fake"));
        assertThat(provider.requests).containsExactly(List.of("<p>Hello</p>", "Yes &amp; no", "Two<br>lines"));
    }

    @Test
    void leavesOutABlankPost() {
        var translation = translator.translate(ALICE, "", List.of("A cat"), "en", "fr");

        assertThat(translation.html()).isEmpty();
        assertThat(translation.texts()).containsExactly("fr A cat");
        assertThat(provider.requests).containsExactly(List.of("A cat"));
    }

    @Test
    void asksForEachTranslationOnce() {
        translate(ALICE, "Hello");
        translate(BOB, "Hello");
        assertThat(provider.requests).hasSize(1);

        translate(ALICE, "Hello, edited");
        translator.translate(ALICE, "Hello", List.of(), null, "fr");
        assertThat(provider.requests).hasSize(3);

        nanos.addAndGet(Duration.ofDays(2).toNanos());
        translate(ALICE, "Hello");
        assertThat(provider.requests).hasSize(4);
    }

    @Test
    void sharesARequestThatsStillRunning() {
        translator.languages();
        var hold = new CountDownLatch(1);
        provider.hold = hold;

        var first = CompletableFuture.supplyAsync(() -> translate(ALICE, "Hello"));
        await().until(() -> provider.requests.size() == 1);
        var second = CompletableFuture.supplyAsync(() -> translate(BOB, "Hello"));
        hold.countDown();

        assertThat(first.join()).isEqualTo(second.join());
        assertThat(provider.requests).hasSize(1);
    }

    @Test
    void doesntKeepAFailure() {
        translator.languages();
        provider.failing = true;
        assertThatThrownBy(() -> translate(ALICE, "Hello")).isInstanceOf(TranslationUnavailableException.class);

        provider.failing = false;
        assertThat(translate(ALICE, "Hello").html()).isEqualTo("fr Hello");
    }

    @Test
    void limitsNewTranslationsForEachAccount() {
        for (var i = 0; i < Translator.PER_ACCOUNT; i++) {
            translate(ALICE, "Hello " + i);
        }

        assertThatThrownBy(() -> translate(ALICE, "One more")).isInstanceOfSatisfying(TranslationLimitException.class,
                limit -> assertThat(limit.retryAfterSeconds()).isEqualTo("300"));
        assertThat(translate(ALICE, "Hello 0").html()).isEqualTo("fr Hello 0");
        assertThat(translate(BOB, "One more").html()).isEqualTo("fr One more");
        // Now that someone else paid for it.
        assertThat(translate(ALICE, "One more").html()).isEqualTo("fr One more");

        nanos.addAndGet(Translator.WINDOW.toNanos());
        assertThat(translate(ALICE, "Another").html()).isEqualTo("fr Another");
    }

    @Test
    void neverWaitsToSayWhetherAPostIsTranslatable() {
        var hold = new CountDownLatch(1);
        provider.hold = hold;
        assertThat(translator.canTranslateFrom("en")).isFalse();

        hold.countDown();
        await().until(() -> translator.canTranslateFrom("en"));
        assertThat(translator.canTranslateFrom("tlh")).isFalse();
    }

    @Test
    void keepsTheLanguagesWhenTheyCantBeRefreshed() {
        assertThat(translator.languages()).containsOnlyKeys("en", "fr", "und");

        provider.failing = true;
        nanos.addAndGet(Duration.ofHours(2).toNanos());
        translator.languages();
        assertThat(translator.languages()).containsOnlyKeys("en", "fr", "und");

        provider.failing = false;
        provider.languages = Map.of("de", List.of("en"));
        await().until(() -> {
            nanos.addAndGet(Duration.ofHours(2).toNanos());
            return translator.languages().containsKey("de");
        });
    }

    @Test
    void triesAgainForTheLanguagesAfterAMinute() {
        provider.failing = true;
        assertThatThrownBy(translator::languages).isInstanceOf(TranslationUnavailableException.class);

        provider.failing = false;
        assertThatThrownBy(translator::languages).isInstanceOf(TranslationUnavailableException.class);
        nanos.addAndGet(Duration.ofMinutes(1).toNanos());
        assertThat(translator.languages()).containsKey("en");
    }

    @Test
    void refusesWhatItCantTranslate() {
        assertThat(Translator.accepts("", List.of("", " "))).isFalse();
        assertThat(Translator.accepts("é".repeat(60_000), List.of())).isFalse();
        assertThat(Translator.accepts("é".repeat(40_000), List.of("Yes"))).isTrue();
        assertThatThrownBy(() -> translator.translate(ALICE, "Hello", List.of(), "en", "tlh"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void isOffWithoutAProvider() {
        var off = new Translator(null, true, nanos::get);

        assertThat(off.isEnabled()).isFalse();
        assertThat(off.languages()).isEmpty();
        assertThat(off.canTranslateFrom("en")).isFalse();
        assertThat(off.supports("en", "fr")).isFalse();
    }
}
