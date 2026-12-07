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
import dev.biribiri.elysium.text.EmojiHtml;
import dev.biribiri.elysium.text.Hashtags;
import org.springframework.http.CacheControl;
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
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * An account's feed, for feed readers. It lists what anyone can see of the account's own posts: public and unlisted ones
 * that don't reply to other accounts, with no boosts, as Mastodon's does. Replies in the account's own threads stay.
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

    private final ActorService actors;
    private final StatusService statuses;
    private final ProfileService profiles;
    private final MediaAttachments attachments;
    private final CustomEmojis emojis;
    private final InstanceProperties instance;

    AccountFeedController(
            ActorService actors,
            StatusService statuses,
            ProfileService profiles,
            MediaAttachments attachments,
            CustomEmojis emojis,
            InstanceProperties instance) {
        this.actors = actors;
        this.statuses = statuses;
        this.profiles = profiles;
        this.attachments = attachments;
        this.emojis = emojis;
        this.instance = instance;
    }

    /**
     * Readers ask for any of several XML types, or for none, so this doesn't declare what it produces: the type it sets is
     * sent whatever they accept.
     */
    @GetMapping("/users/{username}.rss")
    ResponseEntity<byte[]> rss(@PathVariable String username) {
        return ResponseEntity.ok()
                .contentType(new MediaType("application", "rss+xml", StandardCharsets.UTF_8))
                .cacheControl(CACHE)
                .body(RssFeed.write(feed(username, "rss")));
    }

    private AccountFeed feed(String username, String extension) {
        var actor = actors.findLocalByUsername(username)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        var found = statuses.findByAccount(actor.id(), Optional.empty(), true, true,
                new IdPage(ENTRIES, null, null, null));
        var ids = found.stream().map(Status::id).toList();
        var foundAttachments = attachments.findByStatuses(ids);
        var foundEmojis = emojis.findForStatuses(ids);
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
                        name,
                        status.spoilerText(),
                        html(status, foundEmojis.getOrDefault(status.id(), List.of())),
                        List.copyOf(Hashtags.names(status.text())),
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
