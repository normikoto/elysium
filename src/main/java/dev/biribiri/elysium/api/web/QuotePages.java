package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.content.BoostService;
import dev.biribiri.elysium.content.QuoteService;
import dev.biribiri.elysium.content.StatusService;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Pages through a status's accepted quotes, for Mastodon's path and for Pleroma's, which pleroma-fe reads.
 */
@Component
class QuotePages {

    private final BoostService boosts;
    private final StatusService statuses;
    private final QuoteService quotes;
    private final StatusResponses responses;

    QuotePages(BoostService boosts, StatusService statuses, QuoteService quotes, StatusResponses responses) {
        this.boosts = boosts;
        this.statuses = statuses;
        this.quotes = quotes;
        this.responses = responses;
    }

    /**
     * Lists the accepted quotes of a status the viewer can see, or of the status a boost's ID boosts.
     *
     * @param path the path before the status's ID, which the {@code Link} header's pages go to
     * @param end  the path after the status's ID
     * @throws RecordNotFoundException if the viewer can't see the status
     */
    ResponseEntity<List<StatusResponse>> page(
            String path, String end, UUID viewer, String id, @Nullable String limit, @Nullable String maxId,
            @Nullable String sinceId, @Nullable String minId) {
        var status = RequestParameters.uuid(id).flatMap(boosts::original)
                .flatMap(statusId -> statuses.findVisible(statusId, Optional.of(viewer)))
                .orElseThrow(RecordNotFoundException::new);
        var page = RequestParameters.page(limit, maxId, sinceId, minId);
        return responses.page(path + status.id() + end, Map.of(), page,
                quotes.findAccepted(status.id(), viewer, page), Optional.of(viewer), Optional.empty());
    }
}
