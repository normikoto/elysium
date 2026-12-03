package dev.biribiri.elysium.federation.inbound;

import com.github.kagkarlsson.scheduler.SchedulerClient;
import com.github.kagkarlsson.scheduler.task.CompletionHandler;
import com.github.kagkarlsson.scheduler.task.Task;
import com.github.kagkarlsson.scheduler.task.TaskDescriptor;
import dev.biribiri.elysium.federation.http.HostBusyException;
import dev.biribiri.elysium.federation.signature.ActivityDocuments;
import dev.biribiri.elysium.federation.signature.DocumentFetchException;
import dev.biribiri.elysium.actor.Actor;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.content.QuoteService;
import dev.biribiri.elysium.content.QuoteState;
import dev.biribiri.elysium.content.QuoteVerificationNeeded;
import dev.biribiri.elysium.content.Status;
import dev.biribiri.elysium.content.StatusQuote;
import dev.biribiri.elysium.content.StatusService;
import dev.biribiri.elysium.jobs.Jobs;
import dev.biribiri.elysium.jobs.PermanentJobFailure;
import dev.biribiri.elysium.moderation.DomainBlocks;
import dev.biribiri.elysium.jobs.TemporaryJobFailure;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Lazy;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.net.URI;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Checks whether another server's quote is approved, as FEP-044f says to, before it shows what it quotes: it's the
 * author's own status, or the quoted author's server serves a {@code QuoteAuthorization} that names both statuses and is
 * the quoted author's. A quote of a local status is decided by this server's own record, and one from a server that can't
 * ask for approval needs none, unless it's of a local status whose author wouldn't have approved it.
 *
 * <p>The quoted status is fetched if it isn't stored, signed as the instance actor, as a boosted one is, and only if it's
 * one that anyone can see. The quote's server chose both URLs, so each fetch takes a turn in {@link TargetFetchTurns}.
 * A quote that can't be checked stays pending, and isn't shown.
 */
@Component
class QuoteVerifications {

    static final TaskDescriptor<QuoteVerificationJob> TASK =
            TaskDescriptor.of("quote-verification", QuoteVerificationJob.class);

    private static final Logger log = LoggerFactory.getLogger(QuoteVerifications.class);

    private final QuoteService quotes;
    private final StatusService statuses;
    private final ActorService actors;
    private final NoteStorage storage;
    private final ActivityDocuments documents;
    private final TargetFetchTurns turns;
    private final DomainBlocks blocks;
    private final SchedulerClient scheduler;

    /**
     * @param scheduler lazy, because the scheduler needs this task, which needs this
     */
    QuoteVerifications(
            QuoteService quotes,
            StatusService statuses,
            ActorService actors,
            NoteStorage storage,
            ActivityDocuments documents,
            TargetFetchTurns turns,
            DomainBlocks blocks,
            @Lazy SchedulerClient scheduler) {
        this.quotes = quotes;
        this.statuses = statuses;
        this.actors = actors;
        this.storage = storage;
        this.documents = documents;
        this.turns = turns;
        this.blocks = blocks;
        this.scheduler = scheduler;
    }

    /**
     * The job is named by what's being checked, so that a repeat queues nothing, and a new {@code QuoteAuthorization}
     * gets a check of its own.
     */
    @ApplicationModuleListener
    public void on(QuoteVerificationNeeded event) {
        quotes.find(event.statusId()).filter(quote -> quote.state() == QuoteState.PENDING).ifPresent(quote -> {
            var approval = Objects.toString(quote.approvalUri(), "");
            Jobs.schedule(scheduler, TASK,
                    new QuoteVerificationJob(quote.statusId(), quote.quotedUri().toString(),
                            quote.approvalUri() == null ? null : approval, event.fetchQuoted(),
                            Instant.now().truncatedTo(ChronoUnit.MICROS), null, null),
                    "quote-verification", quote.statusId().toString(), quote.quotedUri().toString(), approval,
                    Boolean.toString(event.fetchQuoted()));
        });
    }

    @Bean
    static Task<QuoteVerificationJob> quoteVerification(ObjectProvider<QuoteVerifications> quoteVerifications) {
        return Jobs.task(TASK, job -> quoteVerifications.getObject().run(job));
    }

    /**
     * @return what to do with the job, which is to wait for a turn if one hasn't come yet
     * @throws TemporaryJobFailure if a server couldn't be reached, which is worth trying again
     */
    CompletionHandler<QuoteVerificationJob> run(QuoteVerificationJob job) {
        var quotedUri = URI.create(job.quotedUri());
        var approvalUri = job.approvalUri() == null ? null : URI.create(job.approvalUri());
        var quote = quotes.find(job.statusId()).filter(found -> found.state() == QuoteState.PENDING
                && found.quotedUri().equals(quotedUri) && Objects.equals(found.approvalUri(), approvalUri));
        var quoting = quote.flatMap(found -> statuses.findStored(found.statusId()));
        if (quote.isEmpty() || quoting.isEmpty()) {
            return Jobs.done();
        }
        try {
            var quoted = quotedOf(quote.get());
            if (quoted.isEmpty() && !quote.get().linked() && job.fetchQuoted()) {
                var fetched = fetchQuoted(job, quotedUri, quoting.get());
                if (fetched.isPresent()) {
                    return fetched.get();
                }
                quoted = quotes.find(job.statusId()).flatMap(this::quotedOf);
            }
            if (quoted.isEmpty()) {
                return Jobs.done();
            }
            return check(job, quote.get(), quoting.get(), quoted.get(), approvalUri);
        } catch (PermanentJobFailure e) {
            // Such as an author who's been suspended here, which isn't worth parking the job for.
            log.debug("Not checking the quote of {}: {}", job.quotedUri(), e.getMessage());
            return Jobs.done();
        }
    }

    private Optional<Status> quotedOf(StatusQuote quote) {
        return Optional.ofNullable(quote.quotedStatusId()).flatMap(statuses::findStored);
    }

    /**
     * @return what to do with the job if it has to wait, or empty once the quoted status is stored, or can't be
     */
    private Optional<CompletionHandler<QuoteVerificationJob>> fetchQuoted(
            QuoteVerificationJob job, URI quotedUri, Status quoting) {
        if (blocks.isBlocked(quotedUri.getHost())) {
            return Optional.of(Jobs.done());
        }
        var turn = take(quotedUri, quoting, job.noteTurn());
        if (turn.isEmpty()) {
            return Optional.of(Jobs.done());
        }
        if (turn.get().isAfter(Instant.now())) {
            return Optional.of(Jobs.waitUntil(turn.get(), job.withNoteTurn(turn.get())));
        }
        Optional<AttributedNote> fetched;
        try {
            fetched = AttributedNote.fetch(quotedUri, documents);
        } catch (HostBusyException e) {
            return Optional.of(Jobs.waitForHost(job, job::withNoteTurn));
        }
        if (fetched.isEmpty()) {
            return Optional.of(Jobs.done());
        }
        storage.storeQuoted(fetched.get().note(), fetched.get().author());
        return Optional.empty();
    }

    private CompletionHandler<QuoteVerificationJob> check(
            QuoteVerificationJob job, StatusQuote quote, Status quoting, Status quoted, @Nullable URI approvalUri) {
        var settlement = quotes.settleWithoutProof(quote, quoting, quoted);
        switch (settlement) {
            case ACCEPTED, REJECTED -> {
                finish(quote, approvalUri, settlement == QuoteService.Settlement.ACCEPTED);
                return Jobs.done();
            }
            case NEEDS_REVIEW -> {
                quotes.awaitReview(quote.statusId(), quote.quotedUri());
                return Jobs.done();
            }
            case LEFT_PENDING -> {
                return Jobs.done();
            }
            case NEEDS_PROOF -> {
            }
        }
        var quotedAuthor = actors.findById(quoted.actorId()).map(Actor::uri);
        if (quotedAuthor.isEmpty() || approvalUri == null || quotes.wasApprovalDeleted(approvalUri, quotedAuthor.get())
                || !Inbox.isOnActorsServer(approvalUri, quotedAuthor.get()) || blocks.isBlocked(approvalUri.getHost())) {
            return Jobs.done();
        }
        var turn = take(approvalUri, quoting, job.stampTurn());
        if (turn.isEmpty()) {
            return Jobs.done();
        }
        if (turn.get().isAfter(Instant.now())) {
            return Jobs.waitUntil(turn.get(), job.withStampTurn(turn.get()));
        }
        Optional<JsonNode> stamp;
        try {
            stamp = fetch(approvalUri);
        } catch (HostBusyException e) {
            return Jobs.waitForHost(job, job::withStampTurn);
        }
        if (stamp.isPresent() && isAuthorization(stamp.get(), approvalUri, quotedAuthor.get(), quoting.uri(), quoted.uri())) {
            finish(quote, approvalUri, true);
        } else {
            log.debug("Not approving the quote {}, whose QuoteAuthorization doesn't match", quoting.uri());
        }
        return Jobs.done();
    }

    private void finish(StatusQuote quote, @Nullable URI approvalUri, boolean accepted) {
        quotes.verified(quote.statusId(), quote.quotedUri(), approvalUri, accepted);
    }

    /**
     * FEP-044f's checks: it's what it says it is, from the quoted author, about these two statuses.
     */
    static boolean isAuthorization(JsonNode stamp, URI id, URI quotedAuthor, URI quote, URI quoted) {
        return ActivityJson.types(stamp.path("type")).contains("QuoteAuthorization")
                && ActivityObject.uriOf(stamp.path("id")).equals(Optional.of(id))
                && ActivityJson.ids(stamp.path("attributedTo")).equals(List.of(quotedAuthor.toString()))
                && ActivityObject.uriOf(stamp.path("interactingObject")).equals(Optional.of(quote))
                && ActivityObject.uriOf(stamp.path("interactionTarget")).equals(Optional.of(quoted));
    }

    /**
     * @param quoting charged for the fetch, since its server chose what to fetch
     */
    private Optional<Instant> take(URI target, Status quoting, @Nullable Instant held) {
        var turn = turns.take(target, TargetFetchTurns.senderOf(quoting.uri()), held, Instant.now());
        if (turn.isEmpty()) {
            log.debug("Not checking a quote, since too many fetches are waiting for {}", target.getHost());
        }
        return turn;
    }

    /**
     * @return the document, or empty if it's gone, or can't be read
     * @throws TemporaryJobFailure if its server couldn't be reached, which is worth trying again
     */
    private Optional<JsonNode> fetch(URI id) {
        try {
            return Optional.of(documents.fetch(id));
        } catch (DocumentFetchException e) {
            if (e.isTemporary()) {
                throw new TemporaryJobFailure(e.getMessage(), e);
            }
            log.debug("Not checking a quote, since {} couldn't be fetched: {}", id, e.getMessage());
            return Optional.empty();
        }
    }
}
