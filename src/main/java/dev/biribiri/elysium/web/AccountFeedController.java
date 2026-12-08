package dev.biribiri.elysium.web;

import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.actor.IdPage;
import dev.biribiri.elysium.actor.InstanceProperties;
import dev.biribiri.elysium.actor.ProfileService;
import dev.biribiri.elysium.content.CustomEmoji;
import dev.biribiri.elysium.content.MediaAttachment;
import dev.biribiri.elysium.content.MediaAttachments;
import dev.biribiri.elysium.content.CustomEmojis;
import dev.biribiri.elysium.content.Status;
import dev.biribiri.elysium.content.StatusService;
import dev.biribiri.elysium.ratelimit.ClientAddresses;
import dev.biribiri.elysium.ratelimit.RateLimiter;
import dev.biribiri.elysium.text.EmojiHtml;
import com.github.benmanes.caffeine.cache.Ticker;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * An account's feed, for feed readers. It lists what anyone can see of the account's own posts: public and unlisted ones
 * that don't reply to other accounts, with no boosts, as Mastodon's does. Replies in the account's own threads stay.
 *
 * <p>Anyone can fetch feeds, so they're limited per address, as the client API is without a token.
 */
@Controller
class AccountFeedController {

    /**
     * As many as Mastodon's feeds have.
     */
    private static final int ENTRIES = 20;

    /**
     * Readers poll feeds, often many at once for a popular account, and a minute late is still news to them.
     */
    private static final CacheControl CACHE = CacheControl.maxAge(Duration.ofMinutes(1)).cachePublic();

    /**
     * Readers poll each feed every 15 minutes or more, so this leaves room for a feed service that follows many accounts
     * here from one address, while a scraper can't fetch more than one feed every few seconds. Requests for accounts that
     * don't exist count too, so that guessing usernames uses it up.
     */
    static final int FEEDS_PER_ADDRESS = 60;
    static final Duration FEED_WINDOW = Duration.ofMinutes(5);
    private static final int MAX_TRACKED_ADDRESSES = 100_000;

    private final ActorService actors;
    private final StatusService statuses;
    private final ProfileService profiles;
    private final MediaAttachments attachments;
    private final CustomEmojis emojis;
    private final InstanceProperties instance;
    private final ClientAddresses clients;
    private final boolean limited;
    private final RateLimiter feedsByAddress;

    /**
     * @param limited the setting that turns off the other limits on what anyone can do, for operators who enforce their
     *                own in front of the server. It belongs to {@code auth}, whose settings other modules can't see
     */
    AccountFeedController(
            ActorService actors,
            StatusService statuses,
            ProfileService profiles,
            MediaAttachments attachments,
            CustomEmojis emojis,
            InstanceProperties instance,
            ClientAddresses clients,
            @Value("${elysium.rate-limit.enabled:true}") boolean limited) {
        this.clients = clients;
        this.limited = limited;
        this.feedsByAddress = new RateLimiter(
                FEEDS_PER_ADDRESS, FEED_WINDOW, MAX_TRACKED_ADDRESSES, Ticker.systemTicker());
        this.actors = actors;
        this.statuses = statuses;
        this.profiles = profiles;
        this.attachments = attachments;
        this.emojis = emojis;
        this.instance = instance;
    }

    /**
     * Readers ask for any of several types, or for none, so these don't declare what they produce: the type each sets is
     * sent whatever they accept.
     */
    @GetMapping("/users/{username}.rss")
    ResponseEntity<byte[]> rss(@PathVariable String username, HttpServletRequest request) {
        return serve(username, request, "rss", RssFeed.MEDIA_TYPE, RssFeed::write);
    }

    @GetMapping("/users/{username}.atom")
    ResponseEntity<byte[]> atom(@PathVariable String username, HttpServletRequest request) {
        return serve(username, request, "atom", AtomFeed.MEDIA_TYPE, AtomFeed::write);
    }

    /**
     * Not at {@code .json}, which Mastodon serves an account's actor at.
     */
    @GetMapping("/users/{username}.feed.json")
    ResponseEntity<byte[]> json(@PathVariable String username, HttpServletRequest request) {
        return serve(username, request, "feed.json", JsonFeed.MEDIA_TYPE, JsonFeed::write);
    }

    private ResponseEntity<byte[]> serve(String username, HttpServletRequest request, String extension,
                                         String mediaType, Function<AccountFeed, byte[]> writer) {
        var wait = tryFetch(request);
        if (wait.isPresent()) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .header(HttpHeaders.RETRY_AFTER, RateLimiter.retryAfterSeconds(wait.get()))
                    .build();
        }
        return ResponseEntity.ok()
                .contentType(new MediaType(MediaType.parseMediaType(mediaType), StandardCharsets.UTF_8))
                .cacheControl(CACHE)
                .body(writer.apply(feed(username, extension)));
    }

    /**
     * @return how long to wait, if the request isn't allowed
     */
    private Optional<Duration> tryFetch(HttpServletRequest request) {
        if (!limited) {
            return Optional.empty();
        }
        // Taken before the proxy check, because it's what warns the operator about a misconfigured proxy.
        var address = clients.keyFor(request);
        // Behind a proxy that hides its clients' addresses, one busy reader would lock every other reader out.
        if (clients.seemsToBeAProxy(request)) {
            return Optional.empty();
        }
        if (feedsByAddress.tryAcquire(address).isPresent()) {
            return Optional.empty();
        }
        return Optional.of(feedsByAddress.timeUntilReset(address));
    }

    private AccountFeed feed(String username, String extension) {
        var actor = actors.findLocalByUsername(username)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        var found = statuses.findByAccount(actor.id(), Optional.empty(), true, true,
                new IdPage(ENTRIES, null, null, null));
        var ids = found.stream().map(Status::id).toList();
        var foundAttachments = attachments.findByStatuses(ids);
        var foundEmojis = emojis.findForStatuses(ids);
        // The stored tags, since a Markdown post's text has code and link targets that aren't tags.
        var foundTags = statuses.findTags(ids);
        var profile = profiles.find(actor.id());
        var page = "/users/" + actor.username();
        var name = profile.displayName().isBlank() ? "@" + actor.username() : profile.displayName();
        return new AccountFeed(
                name,
                instance.resolve(page),
                instance.resolve(page + "." + extension),
                profile.note(),
                profile.avatar() == null ? null : profile.avatar().url(instance, false),
                found.stream().map(status -> new AccountFeed.Entry(
                        status.link(),
                        status.publishedAt(),
                        Objects.requireNonNullElse(status.editedAt(), status.publishedAt()),
                        name,
                        status.spoilerText(),
                        html(status, foundEmojis.getOrDefault(status.id(), List.of())),
                        foundTags.getOrDefault(status.id(), List.of()),
                        foundAttachments.getOrDefault(status.id(), List.of()).stream().map(this::media).toList()
                )).toList());
    }

    /**
     * A reader shows the whole description once an entry is opened, so the content warning goes before the content, as on
     * Mastodon, rather than hiding it.
     */
    private String html(Status status, List<CustomEmoji> statusEmojis) {
        Map<String, String> urls = statusEmojis.stream().collect(Collectors.toMap(
                CustomEmoji::shortcode, emoji -> emoji.url(instance).toString(), (first, second) -> first));
        var content = EmojiHtml.render(status.content(), urls);
        return status.spoilerText().isEmpty()
                ? content
                : "<p>" + EmojiHtml.renderText(status.spoilerText(), urls) + "</p><hr />" + content;
    }

    private AccountFeed.Media media(MediaAttachment attachment) {
        return new AccountFeed.Media(
                attachment.url(instance), attachment.contentType(), attachment.fileSize(), attachment.description());
    }
}
