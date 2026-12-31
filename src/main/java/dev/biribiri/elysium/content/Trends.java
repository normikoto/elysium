package dev.biribiri.elysium.content;

import dev.biribiri.elysium.content.internal.StatusRepository;
import dev.biribiri.elysium.content.internal.TrendsRepository;
import dev.biribiri.elysium.content.internal.TrendsRepository.Listing;
import dev.biribiri.elysium.text.Hashtags;
import dev.biribiri.elysium.text.SharedLinks;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Trending tags, links, and statuses, and admins' decisions about which of them may trend. Callers check
 * {@link #enabled}, which {@code elysium.trends.enabled} sets, before listing them for everyone. Without a decision, an
 * item trends unless {@code elysium.trends.review-required} is set.
 */
@Service
public class Trends {

    public record Sharing(String value, List<TagDay> history) {
    }

    /**
     * @param trendable whether an admin let it trend, or null if none has decided
     */
    public record Reviewed<T>(T item, @Nullable Boolean trendable) {
    }

    private final TrendsRepository trends;
    private final StatusRepository statuses;
    private final boolean enabled;
    private final boolean reviewRequired;

    Trends(TrendsRepository trends, StatusRepository statuses,
           @Value("${elysium.trends.enabled:true}") boolean enabled,
           @Value("${elysium.trends.review-required:false}") boolean reviewRequired) {
        this.trends = trends;
        this.statuses = statuses;
        this.enabled = enabled;
        this.reviewRequired = reviewRequired;
    }

    public boolean enabled() {
        return enabled;
    }

    public boolean reviewRequired() {
        return reviewRequired;
    }

    /**
     * Whether it's listed for everyone, if it ranks.
     */
    public boolean trendable(Reviewed<?> reviewed) {
        var decided = reviewed.trendable();
        return decided == null ? !reviewRequired : decided;
    }

    /**
     * Whether it's waiting for an admin before it can trend.
     */
    public boolean requiresReview(Reviewed<?> reviewed) {
        return reviewed.trendable() == null && reviewRequired;
    }

    public List<Sharing> tags(Optional<UUID> viewer, int limit, int offset) {
        return items(trends.tags(publicListing(), viewer, limit, offset));
    }

    public List<Sharing> links(Optional<UUID> viewer, int limit, int offset) {
        return items(trends.links(publicListing(), viewer, limit, offset));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<Status> statuses(Optional<UUID> viewer, int limit, int offset) {
        return items(trends.statuses(publicListing(), viewer, limit, offset));
    }

    /**
     * Finds a link that trends now, for anyone. Unlike the lists, this checks {@link #enabled} itself, so nothing trends
     * while trends are off. A link stays trending for a viewer who has hidden the accounts that share it.
     *
     * @return the link as it's stored, or empty if it isn't a link's URL or isn't trending
     */
    public Optional<String> trendingLink(String url) {
        if (!enabled) {
            return Optional.empty();
        }
        return SharedLinks.normalize(url).filter(link -> trends.isLinkTrending(publicListing(), link));
    }

    /**
     * Ranks tags as {@link #tags} does, for no one in particular, keeping those that aren't allowed to trend, so that
     * admins can review them. The other lists for admins are the same.
     */
    public List<Reviewed<Sharing>> tagsToReview(int limit, int offset) {
        return trends.tags(Listing.ALL, Optional.empty(), limit, offset);
    }

    public List<Reviewed<Sharing>> linksToReview(int limit, int offset) {
        return trends.links(Listing.ALL, Optional.empty(), limit, offset);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<Reviewed<Status>> statusesToReview(int limit, int offset) {
        return trends.statuses(Listing.ALL, Optional.empty(), limit, offset);
    }

    /**
     * Decides whether a tag may trend. It can be decided before anyone uses it.
     *
     * @param name a tag's name, with or without its {@code #}
     * @return the tag with its week of history, or empty if the name isn't a tag's
     */
    @Transactional
    public Optional<Reviewed<Sharing>> reviewTag(String name, boolean trendable) {
        return Hashtags.parse(name).map(tag -> {
            trends.reviewTag(tag, trendable);
            return new Reviewed<>(trends.tag(tag), trendable);
        });
    }

    /**
     * Decides whether a link may trend. It can be decided before anyone shares it.
     *
     * @param id the link's {@link #linkId}
     * @return the link with its week of history, or empty if the ID isn't a link's
     */
    @Transactional
    public Optional<Reviewed<Sharing>> reviewLink(String id, boolean trendable) {
        return linkUrl(id).map(url -> {
            trends.reviewLink(url, trendable);
            return new Reviewed<>(trends.link(url), trendable);
        });
    }

    /**
     * Decides whether a status may trend.
     *
     * @return the status, or empty if there's no public original status of an active account with that ID, since no
     * other kind can trend
     */
    @Transactional
    public Optional<Reviewed<Status>> reviewStatus(UUID id, boolean trendable) {
        if (!trends.reviewStatus(id, trendable)) {
            return Optional.empty();
        }
        return statuses.findById(id).map(status -> new Reviewed<>(status, trendable));
    }

    /**
     * Identifies a link in a URL path, where an encoded slash in a URL would be refused. It needs nothing stored, and
     * stays the same while the link does.
     */
    public static String linkId(String url) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(url.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * @return the link a {@link #linkId} names, or empty if it isn't a link's ID
     */
    private static Optional<String> linkUrl(String id) {
        try {
            var url = new String(Base64.getUrlDecoder().decode(id), StandardCharsets.UTF_8);
            return SharedLinks.normalize(url).filter(url::equals);
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private Listing publicListing() {
        return reviewRequired ? Listing.APPROVED : Listing.NOT_REJECTED;
    }

    private static <T> List<T> items(List<Reviewed<T>> reviewed) {
        return reviewed.stream().map(Reviewed::item).toList();
    }
}
