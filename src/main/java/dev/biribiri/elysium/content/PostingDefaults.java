package dev.biribiri.elysium.content;

import dev.biribiri.elysium.content.internal.PostingDefaultRepository;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

import java.util.Optional;
import java.util.UUID;

/**
 * What a local account's new statuses get when its client doesn't say.
 */
@Service
public class PostingDefaults {

    private final PostingDefaultRepository repository;

    PostingDefaults(PostingDefaultRepository repository) {
        this.repository = repository;
    }

    /**
     * {@link QuotePolicy#PUBLIC} until the account chooses, as on Mastodon.
     */
    public QuotePolicy quotePolicy(UUID actorId) {
        return repository.findQuotePolicy(actorId).flatMap(QuotePolicy::fromValue).orElse(QuotePolicy.PUBLIC);
    }

    public void setQuotePolicy(UUID actorId, QuotePolicy policy) {
        repository.setQuotePolicy(actorId, policy.value());
    }

    /**
     * {@link OtherQuotes#REJECT} until the account chooses, as on Mastodon.
     */
    public OtherQuotes quoteOthers(UUID actorId) {
        return repository.findQuoteOthers(actorId).flatMap(OtherQuotes::fromValue).orElse(OtherQuotes.REJECT);
    }

    public void setQuoteOthers(UUID actorId, OtherQuotes others) {
        repository.setQuoteOthers(actorId, others.value());
    }

    /**
     * Whether the account has every status with media it posts marked sensitive, whatever its client asks. False until
     * it chooses.
     */
    public boolean sensitive(UUID actorId) {
        return repository.findSensitive(actorId);
    }

    public void setSensitive(UUID actorId, boolean sensitive) {
        repository.setSensitive(actorId, sensitive);
    }

    /**
     * The visibility of the account's new statuses and boosts when its client doesn't say. {@link Visibility#PUBLIC}
     * until it chooses, as on Mastodon.
     */
    public Visibility visibility(UUID actorId) {
        return repository.findVisibility(actorId).map(Visibility::fromValue).orElse(Visibility.PUBLIC);
    }

    /**
     * @throws InvalidStatusException for {@link Visibility#DIRECT}, which can't be a default, as on Mastodon, since a
     *                                boost can't be direct
     */
    public void setVisibility(UUID actorId, Visibility visibility) {
        if (visibility == Visibility.DIRECT) {
            throw new InvalidStatusException("Direct can't be the default visibility");
        }
        repository.setVisibility(actorId, visibility.value());
    }

    /**
     * The language code of the account's new statuses when its client doesn't say. Empty until it chooses, which leaves
     * them without a language.
     */
    public Optional<String> language(UUID actorId) {
        return repository.findLanguage(actorId);
    }

    /**
     * @param language a language code such as {@code en} or {@code pt-BR}, or null or blank for none
     * @throws InvalidStatusException if it isn't a language code
     */
    public void setLanguage(UUID actorId, @Nullable String language) {
        var code = language == null || language.isBlank() ? null : language.strip();
        if (code != null && !StatusService.isLanguageCode(code)) {
            throw new InvalidStatusException("Language is not a valid language code");
        }
        repository.setLanguage(actorId, code);
    }

    public void removeFor(UUID actorId) {
        repository.removeFor(actorId);
    }
}
