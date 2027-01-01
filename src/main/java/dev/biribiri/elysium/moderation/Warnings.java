package dev.biribiri.elysium.moderation;

import dev.biribiri.elysium.actor.Ids;
import dev.biribiri.elysium.content.Status;
import dev.biribiri.elysium.moderation.internal.WarningRepository;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Warnings that staff gave local accounts, and the accounts' appeals. This only records them: acting on an account, and
 * undoing that when an appeal is approved, is up to {@code auth.AccountActions}.
 */
@Service
public class Warnings {

    /**
     * For a warning, and for an appeal, whose limit is Mastodon's.
     */
    public static final int MAX_TEXT_LENGTH = 2000;

    private final WarningRepository warnings;
    private final ApplicationEventPublisher events;

    Warnings(WarningRepository warnings, ApplicationEventPublisher events) {
        this.warnings = warnings;
        this.events = events;
    }

    /**
     * Records a warning, as part of the transaction that does what it's about.
     *
     * @param text   plain text from {@link #cleanText}
     * @param report the report that it came of, whose statuses it's about, or null
     * @param notify whether to tell the account
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public AccountWarning issue(UUID targetId, @Nullable UUID issuedBy, WarningAction action, String text,
                                @Nullable Report report, boolean notify) {
        return save(new AccountWarning(Ids.timeOrdered(Instant.now()), targetId, issuedBy, action, text,
                report == null || report.statusIds().isEmpty() ? null : report.statusIds(), null, Instant.now(), null),
                report == null ? null : report.id(), notify);
    }

    /**
     * Warns a removed status's author, and tells them, as part of the transaction that removes it.
     *
     * @param text plain text from {@link #cleanText}
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public AccountWarning issueForRemoved(Status removed, UUID issuedBy, String text) {
        return save(new AccountWarning(Ids.timeOrdered(Instant.now()), removed.actorId(), issuedBy,
                WarningAction.DELETE_STATUSES, text, List.of(removed.id()), removed.publishedAt(), Instant.now(), null),
                null, true);
    }

    private AccountWarning save(AccountWarning warning, @Nullable UUID reportId, boolean notify) {
        warnings.insert(warning, reportId);
        if (notify) {
            events.publishEvent(new WarningIssued(warning.id(), warning.targetId()));
        }
        return warning;
    }

    public Optional<AccountWarning> find(UUID id) {
        return Optional.ofNullable(findAll(List.of(id)).get(id));
    }

    /**
     * @return those that exist, by their IDs
     */
    public Map<UUID, AccountWarning> findAll(Collection<UUID> ids) {
        return warnings.findAll(ids).stream().collect(Collectors.toMap(AccountWarning::id, Function.identity()));
    }

    /**
     * An account's warnings, newest first, including those it wasn't told of.
     */
    public List<AccountWarning> listAbout(UUID accountId) {
        return warnings.findAbout(accountId);
    }

    /**
     * Warnings whose appeals wait for staff, the longest waiting first.
     */
    public List<AccountWarning> listWaiting(int limit) {
        return warnings.findWaiting(limit);
    }

    public long countWaiting() {
        return warnings.countWaiting();
    }

    /**
     * Files the account's appeal of a warning. Checking that it's from the account is up to the caller.
     *
     * @throws InvalidWarningException if it's empty or too long, or the warning can't be appealed any more
     */
    @Transactional
    public void appeal(UUID warningId, @Nullable String text) {
        var cleaned = cleanText(text);
        if (cleaned.isEmpty()) {
            throw new InvalidWarningException("Say why you're appealing.");
        }
        var warning = find(warningId).filter(found -> found.isAppealable(Instant.now()));
        if (warning.isEmpty() || !warnings.insertAppeal(warningId, cleaned)) {
            throw new InvalidWarningException("This warning can't be appealed any more.");
        }
        events.publishEvent(new AppealFiled(warningId, warning.get().targetId()));
    }

    /**
     * Records what staff decided, as part of the transaction that undoes what the warning was about.
     *
     * @return whether the appeal was waiting, which it isn't if someone else decided on it first
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean decide(AccountWarning warning, UUID decidedBy, boolean approved) {
        if (!warnings.decide(warning.id(), decidedBy, approved)) {
            return false;
        }
        events.publishEvent(new AppealDecided(warning.id(), warning.targetId()));
        return true;
    }

    /**
     * @return the text as it's stored, which is empty for null
     * @throws InvalidWarningException if it's too long, or can't be stored
     */
    public static String cleanText(@Nullable String text) {
        if (text == null) {
            return "";
        }
        // Browsers send a text area's line breaks as two characters, but count each as one against its maxlength.
        var cleaned = text.replace("\r\n", "\n").strip();
        if (cleaned.length() > MAX_TEXT_LENGTH) {
            throw new InvalidWarningException("The text can't be longer than %d characters.".formatted(MAX_TEXT_LENGTH));
        }
        if (!Comments.isStorable(cleaned)) {
            throw new InvalidWarningException("The text can't contain invalid characters.");
        }
        return cleaned;
    }

    /**
     * Removes a deleted account's warnings, and its name from those it gave and the appeals it decided.
     */
    void removeForActor(UUID actorId) {
        warnings.deleteAbout(actorId);
        warnings.forgetStaff(actorId);
    }
}
