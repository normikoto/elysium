package dev.biribiri.elysium.translation;

import com.github.benmanes.caffeine.cache.AsyncCache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Ticker;
import dev.biribiri.elysium.ratelimit.RateLimiter;
import dev.biribiri.elysium.translation.internal.DeepL;
import dev.biribiri.elysium.translation.internal.LibreTranslate;
import dev.biribiri.elysium.translation.internal.ProviderHttpClient;
import dev.biribiri.elysium.translation.internal.TranslatableHtml;
import dev.biribiri.elysium.translation.internal.TranslationProvider;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.info.BuildProperties;
import org.springframework.boot.web.server.context.WebServerInitializedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Translates text through the provider the admin set up, if any. Translations are kept in memory for a day, so that a
 * popular post is only paid for once, and each account can only ask for so many new ones.
 */
@Service
public class Translator implements DisposableBean {

    /**
     * What Mastodon lists the languages for text of an unknown language under.
     */
    public static final String UNKNOWN_LANGUAGE = "und";

    /**
     * How many new translations an account can ask for in each {@link #WINDOW}.
     */
    static final int PER_ACCOUNT = 60;
    static final Duration WINDOW = Duration.ofMinutes(5);
    private static final long MAX_TRACKED_ACCOUNTS = 10_000;

    /**
     * DeepL takes requests up to 128 KiB. This leaves room for the markup and escaping that's added.
     */
    private static final int MAX_BYTES = 100 * 1024;

    /**
     * The most texts DeepL has taken in one request.
     */
    private static final int MAX_TEXTS = 50;

    private static final Duration KEPT_FOR = Duration.ofDays(1);
    private static final long MAX_CACHED_CHARACTERS = 16_000_000;

    private static final Duration LANGUAGES_REFRESH = Duration.ofHours(1);
    private static final Duration LANGUAGES_RETRY = Duration.ofMinutes(1);

    private static final Logger log = LoggerFactory.getLogger(Translator.class);

    private final @Nullable TranslationProvider provider;
    private final boolean limited;
    private final Ticker ticker;
    private final Executor executor = task -> Thread.ofVirtual().name("translation").start(task);
    private final RateLimiter newTranslations;
    private final AsyncCache<Request, MachineTranslation> translations;

    private final ReentrantLock languagesLock = new ReentrantLock();
    private @Nullable CompletableFuture<LanguagePairs> refresh;
    private long refreshedAt;
    private volatile @Nullable LanguagePairs languages;

    /**
     * @param limited the setting that turns off the other limits on what accounts can do. It belongs to {@code auth},
     *                whose settings other modules can't see
     */
    @Autowired
    Translator(TranslationProperties properties, JsonMapper json, BuildProperties build,
               @Value("${elysium.rate-limit.enabled:true}") boolean limited) {
        this(provider(properties, json, "Elysium/" + build.getVersion()), limited, Ticker.systemTicker());
    }

    Translator(@Nullable TranslationProvider provider, boolean limited, Ticker ticker) {
        this.provider = provider;
        this.limited = limited;
        this.ticker = ticker;
        this.newTranslations = new RateLimiter(PER_ACCOUNT, WINDOW, MAX_TRACKED_ACCOUNTS, ticker);
        // Failed translations aren't kept. The cache logs why each one failed, so nothing here does.
        this.translations = Caffeine.newBuilder()
                .expireAfterWrite(KEPT_FOR)
                .maximumWeight(MAX_CACHED_CHARACTERS)
                .weigher((Request request, MachineTranslation translation) -> request.characters()
                        + translation.html().length() + characters(translation.texts()))
                .ticker(ticker)
                .executor(executor)
                .buildAsync();
    }

    private static @Nullable TranslationProvider provider(TranslationProperties properties, JsonMapper json, String userAgent) {
        var deepl = properties.deepl();
        if (deepl != null) {
            return new DeepL(new ProviderHttpClient(json, userAgent), Objects.requireNonNull(deepl.apiKey()));
        }
        var libretranslate = properties.libretranslate();
        return libretranslate == null ? null : new LibreTranslate(new ProviderHttpClient(json, userAgent),
                Objects.requireNonNull(libretranslate.url()), libretranslate.apiKey());
    }

    /**
     * Gets the list of languages early, so that the first posts anyone loads can say whether they're translatable. CLI
     * commands have no web server, so they never contact the provider.
     */
    @EventListener(WebServerInitializedEvent.class)
    void loadLanguages() {
        var _ = refreshLanguages();
    }

    public boolean isEnabled() {
        return provider != null;
    }

    /**
     * Waits for the provider if it hasn't listed its languages yet.
     *
     * @return the languages each language can be translated into, or empty if there's no provider
     * @throws TranslationUnavailableException if the provider has never listed them, and can't now
     */
    public Map<String, List<String>> languages() {
        return provider == null ? Map.of() : loadedLanguages().list();
    }

    /**
     * Whether text in a language can be translated into any other. This never waits, so that a slow provider can't hold up
     * timelines, and it's false until the provider has listed its languages.
     *
     * @param source null if the language isn't known
     */
    public boolean canTranslateFrom(@Nullable String source) {
        if (provider == null) {
            return false;
        }
        var _ = refreshLanguages();
        var known = languages;
        return known != null && known.hasSource(source);
    }

    /**
     * Waits for the provider if it hasn't listed its languages yet.
     *
     * @param source null if the language isn't known
     * @return whether text can be translated from one language into the other
     * @throws TranslationUnavailableException if the provider has never listed its languages, and can't now
     */
    public boolean supports(@Nullable String source, String target) {
        return provider != null && loadedLanguages().find(source, target).isPresent();
    }

    /**
     * Whether there's anything to translate, and not more than a provider takes at once.
     */
    public static boolean accepts(String html, List<String> texts) {
        if (texts.size() >= MAX_TEXTS || (html.isBlank() && texts.stream().allMatch(String::isBlank))) {
            return false;
        }
        long bytes = html.getBytes(StandardCharsets.UTF_8).length;
        for (var text : texts) {
            bytes += text.getBytes(StandardCharsets.UTF_8).length;
        }
        return bytes <= MAX_BYTES;
    }

    /**
     * Waits for the provider, so this mustn't be called inside a database transaction. The text is sent to it as it is,
     * other than protecting links, mentions, and emoji.
     *
     * @param account who's asking, for the limit
     * @param html    HTML that's already safe to show
     * @param texts   plain texts that go with it. Blank ones stay as they are
     * @param source  null for the provider to detect it
     * @throws IllegalArgumentException        if the languages aren't {@linkplain #supports supported}, or the text isn't
     *                                         {@linkplain #accepts accepted}
     * @throws TranslationLimitException       if the account has asked for too many new translations
     * @throws TranslationUnavailableException if the provider fails, or is over its quota
     */
    public MachineTranslation translate(
            UUID account, String html, List<String> texts, @Nullable String source, String target) {
        var chosen = provider;
        if (chosen == null || !accepts(html, texts)) {
            throw new IllegalArgumentException("This can't be translated");
        }
        var pair = loadedLanguages().find(source, target)
                .orElseThrow(() -> new IllegalArgumentException("These languages aren't supported"));
        var request = new Request(html, List.copyOf(texts), pair);
        if (limited && translations.getIfPresent(request) == null) {
            var key = account.toString();
            // A failure still counts, since the provider may have charged for it.
            var _ = newTranslations.tryAcquire(key).orElseThrow(
                    () -> new TranslationLimitException(newTranslations.timeUntilReset(key)));
        }
        var translation = translations.get(request, (missing, running) ->
                CompletableFuture.supplyAsync(() -> request(chosen, missing), running));
        try {
            return join(translation);
        } catch (TranslationUnavailableException e) {
            // The cache also drops it, but maybe only after this returns, and trying again shouldn't find it.
            translations.asMap().remove(request, translation);
            throw e;
        }
    }

    private static MachineTranslation request(TranslationProvider provider, Request request) {
        // Providers charge for or choke on blank texts, so only the others are sent.
        var prepared = new ArrayList<String>();
        if (!request.html().isBlank()) {
            prepared.add(TranslatableHtml.prepare(request.html()));
        }
        request.texts().stream().filter(text -> !text.isBlank()).map(TranslatableHtml::prepareText).forEach(prepared::add);
        TranslationProvider.Result result;
        try {
            result = provider.translate(prepared, request.pair().source(), request.pair().providerTarget());
        } catch (IOException e) {
            throw new CompletionException(e);
        }
        var translated = result.html().iterator();
        var html = request.html().isBlank() ? request.html() : TranslatableHtml.restore(translated.next());
        var texts = request.texts().stream()
                .map(text -> text.isBlank() ? text : TranslatableHtml.restoreText(translated.next()))
                .toList();
        var detected = result.sourceLanguage();
        return new MachineTranslation(html, texts,
                detected == null ? UNKNOWN_LANGUAGE : LanguageCodes.normalize(detected),
                request.pair().target(), provider.name());
    }

    private LanguagePairs loadedLanguages() {
        var refreshing = refreshLanguages();
        var known = languages;
        return known != null ? known : join(refreshing);
    }

    /**
     * Starts getting the languages if that's due. A failure keeps the ones already known.
     *
     * @return the latest try, which may still be running
     */
    private CompletableFuture<LanguagePairs> refreshLanguages() {
        var chosen = provider;
        if (chosen == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("There's no provider"));
        }
        languagesLock.lock();
        try {
            var latest = refresh;
            if (latest != null) {
                var wait = latest.isCompletedExceptionally() ? LANGUAGES_RETRY : LANGUAGES_REFRESH;
                if (!latest.isDone() || ticker.read() - refreshedAt < wait.toNanos()) {
                    return latest;
                }
            }
            refreshedAt = ticker.read();
            var started = CompletableFuture.supplyAsync(() -> requestLanguages(chosen), executor);
            refresh = started;
            return started;
        } finally {
            languagesLock.unlock();
        }
    }

    private LanguagePairs requestLanguages(TranslationProvider provider) {
        try {
            var pairs = new LanguagePairs(provider.languages());
            languages = pairs;
            return pairs;
        } catch (IOException e) {
            log.warn("Couldn't get the languages that {} supports: {}", provider.name(), e.toString());
            throw new CompletionException(e);
        }
    }

    private static <T> T join(CompletableFuture<T> future) {
        try {
            return future.join();
        } catch (CompletionException e) {
            throw new TranslationUnavailableException(Objects.requireNonNullElse(e.getCause(), e));
        }
    }

    private static int characters(List<String> texts) {
        return texts.stream().mapToInt(String::length).sum();
    }

    @Override
    public void destroy() throws IOException {
        if (provider != null) {
            provider.close();
        }
    }

    /**
     * Holds the text itself, so that an edited post is translated again and nothing has to be cleared when one is deleted.
     */
    private record Request(String html, List<String> texts, LanguagePairs.Pair pair) {

        int characters() {
            return html.length() + Translator.characters(texts);
        }
    }
}
