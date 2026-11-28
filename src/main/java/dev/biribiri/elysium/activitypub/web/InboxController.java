package dev.biribiri.elysium.activitypub.web;

import dev.biribiri.elysium.activitypub.inbound.InboundActivity;
import dev.biribiri.elysium.activitypub.inbound.Inbox;
import dev.biribiri.elysium.activitypub.signature.HttpRequestData;
import dev.biribiri.elysium.activitypub.signature.SignatureVerificationException;
import dev.biribiri.elysium.activitypub.signature.SignatureVerificationException.Failure;
import dev.biribiri.elysium.activitypub.signature.SignatureVerifier;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.actor.InstanceActor;
import dev.biribiri.elysium.ratelimit.ClientAddresses;
import dev.biribiri.elysium.ratelimit.RateLimiter;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.Locale;

import static dev.biribiri.elysium.activitypub.vocab.ActivityStreams.ACTIVITY_JSON;
import static dev.biribiri.elysium.activitypub.vocab.ActivityStreams.ANY_LD_JSON;

/**
 * Receives activities from other servers. All inboxes do the same thing, because who an activity is for comes from the
 * activity rather than the URL it was sent to.
 *
 * <p>Three things are limited: the key fetches that an address can cause, through {@link AddressFetchBudgets}, the
 * requests an address can have refused without needing a key, through {@link RefusedDeliveries}, and the activities each
 * server can have stored, which {@link Inbox} checks.
 */
@RestController
@Tag(name = FederationDocs.ACTIVITYPUB_TAG)
// What every inbox answers. FederationApiDocs describes the request.
@ApiResponse(responseCode = "202", description = """
        The activity is queued, repeats one with the same `id`, was forwarded and will be fetched from its origin, or was \
        dropped. A forwarded activity with a valid integrity proof (FEP-8b32) from its `actor` is queued as it was sent. A stored actor's `Delete` of itself whose key is gone is also answered this way, and checked with its \
        server.""")
@ApiResponse(responseCode = "400", description = """
        The signature or digest headers can't be read, the body isn't a UTF-8 JSON object with a string `id`, `type`, \
        and `actor`, or the `id` isn't a valid URI or is over\s""" + InboundActivity.MAX_ID_BYTES + " bytes.")
@ApiResponse(responseCode = "401", description = "There's no signature in a supported format, or it isn't valid.")
@ApiResponse(responseCode = "403", description = """
        The `id` isn't an HTTPS URL on the same host and port as the `actor`, the signer is suspended or deleted, or the \
        signature's key is on a blocked domain.""")
@ApiResponse(responseCode = "413", description = "The body is over " + Inbox.MAX_BODY_BYTES / (1024 * 1024) + " MiB.")
@ApiResponse(responseCode = "415", description = "The `Content-Type` isn't one of those accepted.")
@ApiResponse(responseCode = "429", description = """
        This address has caused too many key fetches or had too many requests refused, or the signer's server has \
        delivered too much.""",
        headers = @Header(name = "Retry-After", description = "Seconds before retrying.",
                schema = @Schema(type = "integer")))
@ApiResponse(responseCode = "503", description = "The sender's key can't be fetched right now.")
class InboxController {

    private static final Logger log = LoggerFactory.getLogger(InboxController.class);

    private final ActorService actors;
    private final Inbox inbox;
    private final SignatureVerifier verifier;
    private final ClientAddresses clients;
    private final AddressFetchBudgets budgets;
    private final RefusedDeliveries refusals;
    private final MeterRegistry meters;

    InboxController(
            ActorService actors,
            Inbox inbox,
            SignatureVerifier verifier,
            ClientAddresses clients,
            AddressFetchBudgets budgets,
            RefusedDeliveries refusals,
            MeterRegistry meters) {
        this.meters = meters;
        this.actors = actors;
        this.inbox = inbox;
        this.verifier = verifier;
        this.clients = clients;
        this.budgets = budgets;
        this.refusals = refusals;
    }

    @PostMapping(path = "/users/{username}/inbox", consumes = {ACTIVITY_JSON, ANY_LD_JSON})
    @Operation(
            operationId = "postToUserInbox",
            summary = "Deliver an activity to a user's inbox",
            description = FederationDocs.INBOX
                    + "\n\nA suspended user's inbox still accepts activities, such as an `Undo` of a `Follow`.",
            parameters = @Parameter(name = "username", description = FederationDocs.USERNAME),
            responses = {
                    @ApiResponse(responseCode = "404", description = "There's no such user."),
                    @ApiResponse(responseCode = "410", description = "The user was deleted.")
            })
    ResponseEntity<Void> personalInbox(@PathVariable String username, HttpServletRequest request) throws IOException {
        // A suspended actor can still be sent things, such as an Undo of a Follow, or it could lose followers it should keep.
        var actor = actors.findAnyLocalByUsername(username);
        if (actor.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        if (actor.get().isDeleted()) {
            return ResponseEntity.status(HttpStatus.GONE).build();
        }
        return counted(request);
    }

    @PostMapping(path = "/inbox", consumes = {ACTIVITY_JSON, ANY_LD_JSON})
    @Operation(
            operationId = "postToSharedInbox",
            summary = "Deliver an activity to the shared inbox",
            description = "Actor documents advertise this URL as `endpoints.sharedInbox`.\n\n" + FederationDocs.INBOX)
    ResponseEntity<Void> sharedInbox(HttpServletRequest request) throws IOException {
        return counted(request);
    }

    @PostMapping(path = InstanceActor.PATH + "/inbox", consumes = {ACTIVITY_JSON, ANY_LD_JSON})
    @Operation(
            operationId = "postToInstanceActorInbox",
            summary = "Deliver an activity to the instance actor's inbox",
            description = FederationDocs.INBOX)
    ResponseEntity<Void> instanceActorInbox(HttpServletRequest request) throws IOException {
        return counted(request);
    }

    /**
     * Counts each request once, by what became of it. One that fails with an exception is counted as {@code error}, since
     * the sender gets a 500 rather than any of the answers described here.
     */
    private ResponseEntity<Void> counted(HttpServletRequest request) throws IOException {
        Answer answer;
        try {
            answer = receive(request);
        } catch (IOException | RuntimeException e) {
            count("error");
            throw e;
        }
        count(answer.outcome());
        return answer.response();
    }

    private record Answer(String outcome, ResponseEntity<Void> response) {
    }

    private Answer receive(HttpServletRequest request) throws IOException {
        var address = clients.keyFor(request);
        // Behind a proxy that hides its clients' addresses, one sender could otherwise stop every server delivering.
        var countRefusals = !clients.seemsToBeAProxy(request);
        if (countRefusals && refusals.isOverLimit(address)) {
            return new Answer("too_many_refused", ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .header(HttpHeaders.RETRY_AFTER, refusals.retryAfter(address))
                    .build());
        }
        var body = readBody(request);
        if (body == null) {
            if (countRefusals) {
                refusals.countTooLarge(address);
            }
            return new Answer("too_large", ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE).build());
        }

        // Called with no transaction open, because this can wait on another server.
        var data = HttpRequestData.from(request, body);
        try {
            var budget = budgets.forAddress(address);
            var signer = verifier.verify(data, budget);
            return respond(inbox.receive(signer, body, budget));
        } catch (SignatureVerificationException e) {
            var unverified = e.keyDocument().flatMap(actor -> inbox.receiveUnverifiedDelete(actor, body));
            if (unverified.isPresent()) {
                return respond(unverified.get());
            }
            log.debug("Refusing a delivery: {}", e.getMessage());
            if (countRefusals) {
                refusals.count(address, e.failure());
            }
            var response = ResponseEntity.status(e.failure().status());
            if (e.failure() == Failure.FETCH_BUDGET_SPENT) {
                response.header(HttpHeaders.RETRY_AFTER, budgets.retryAfter(address));
            }
            return new Answer("signature_" + e.failure().name().toLowerCase(Locale.ROOT), response.build());
        }
    }

    private static Answer respond(Inbox.Result result) {
        return new Answer(result.outcome().name().toLowerCase(Locale.ROOT), switch (result.outcome()) {
            case ACCEPTED, FORWARDED, IGNORED -> ResponseEntity.accepted().build();
            case INVALID -> ResponseEntity.badRequest().build();
            case FORBIDDEN -> ResponseEntity.status(HttpStatus.FORBIDDEN).build();
            case RATE_LIMITED -> ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .header(HttpHeaders.RETRY_AFTER, RateLimiter.retryAfterSeconds(result.retryAfter()))
                    .build();
        });
    }

    /**
     * Counts requests to every inbox together, by what became of them. A 404 or 410 for a user's inbox isn't counted, since
     * it's about the address, not what was sent.
     */
    private void count(String outcome) {
        Counter.builder("elysium.federation.inbox.requests")
                .description("Deliveries from other servers, by what became of them")
                .tag("outcome", outcome)
                .register(meters)
                .increment();
    }

    /**
     * @return the body, or null if it's over the limit
     */
    private static byte @Nullable [] readBody(HttpServletRequest request) throws IOException {
        if (request.getContentLengthLong() > Inbox.MAX_BODY_BYTES) {
            return null;
        }
        var body = request.getInputStream().readNBytes(Inbox.MAX_BODY_BYTES + 1);
        return body.length > Inbox.MAX_BODY_BYTES ? null : body;
    }
}
