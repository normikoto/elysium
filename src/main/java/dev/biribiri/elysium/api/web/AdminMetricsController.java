package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.actor.ActiveAccounts;
import io.swagger.v3.oas.annotations.ExternalDocumentation;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.parameters.RequestBody;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.List;
import java.util.Optional;

/**
 * Follows Mastodon's admin API for the figures on its dashboard: dimensions, measures, and retention.
 */
@RestController
@Tag(name = "Admin: metrics", description = """
        Counts of accounts, statuses, and other servers. Needs the token of an account whose role can do this.""",
        externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "admin/measures/"))
public class AdminMetricsController {

    private static final long MAX_BODY_BYTES = 8 * 1024;

    private static final int MAX_RETENTION_DAYS = 31;
    private static final int MAX_RETENTION_MONTHS = 12;

    private static final String DAYS = """
            Days are in UTC, and results can be up to five minutes old. Dates are used as written, without their time or \
            offset. A form writes nested parameters as `tag_uses[id]`.""";
    private static final String TOO_LARGE = "The body is too large.";
    private static final String INVALID = """
            A date or parameter that a key needs is missing or invalid, or `end_at` is before `start_at`.""";
    private static final String NOT_A_TAG = "A tag's `id` can't be a tag's name.";

    private final AdminDimensions dimensions;
    private final AdminMeasures measures;
    private final ActiveAccounts activeAccounts;
    private final MetricsCache cache;
    private final JsonBodies json;

    AdminMetricsController(AdminDimensions dimensions, AdminMeasures measures, ActiveAccounts activeAccounts,
                           MetricsCache cache, JsonBodies json) {
        this.dimensions = dimensions;
        this.measures = measures;
        this.activeAccounts = activeAccounts;
        this.cache = cache;
        this.json = json;
    }

    @PostMapping("/api/v1/admin/dimensions")
    @PreAuthorize("hasAuthority('SCOPE_admin:read') and hasAuthority('PERMISSION_VIEW_DASHBOARD')")
    @Operation(operationId = "getAdminDimensions", summary = "Break down accounts, statuses, and usage",
            description = DAYS + """


                    Differences from Mastodon:

                    - `languages` counts active accounts by their default language for statuses, for the last\s"""
                    + ActiveAccounts.HALF_YEAR_DAYS + """
                     days at most.
                    - `sources` counts sign-ups from before Elysium recorded their app as `web`.
                    - `space_usage` has `postgresql` and `media`, and `software_versions` has `elysium`, `java`, and \
                    `postgresql`.
                    - `limit` is at most 100, which is also the default.
                    - `space_usage`, `software_versions`, and `instance_accounts` need no dates. A date that's missing \
                    for other keys gets 422.""",
            externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "admin/dimensions/#get"),
            responses = {
                    @ApiResponse(responseCode = "200", description = """
                            The dimensions, in the order asked for. Unknown keys are left out."""),
                    @ApiResponse(responseCode = "404", description = NOT_A_TAG),
                    @ApiResponse(responseCode = "413", description = TOO_LARGE),
                    @ApiResponse(responseCode = "422", description = INVALID)
            })
    @RequestBody(required = true, content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = DimensionsBody.class)))
    public List<AdminDimensionResponse> dimensions(HttpServletRequest request) throws IOException {
        var parameters = parameters(request);
        return parameters.keys().stream()
                .map(key -> dimensions.find(key, parameters))
                .flatMap(Optional::stream)
                .toList();
    }

    @PostMapping("/api/v1/admin/measures")
    @PreAuthorize("hasAuthority('SCOPE_admin:read') and hasAuthority('PERMISSION_VIEW_DASHBOARD')")
    @Operation(operationId = "getAdminMeasures", summary = "Count accounts, statuses, and reports by day",
            description = DAYS + """


                    Differences from Mastodon:

                    - `active_users` covers the last\s""" + ActiveAccounts.HALF_YEAR_DAYS + """
                     days at most.
                    - `interactions` leaves out favourites, boosts, and replies that have been undone or deleted since.
                    - `tag_*` counts what a tag's `history` does.
                    - `instance_media_attachments` leaves out previews.
                    - Missing `keys`, dates, or parameters get 422.""",
            externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "admin/measures/#get"),
            responses = {
                    @ApiResponse(responseCode = "200", description = """
                            The measures, in the order asked for. Unknown keys are left out."""),
                    @ApiResponse(responseCode = "404", description = NOT_A_TAG),
                    @ApiResponse(responseCode = "413", description = TOO_LARGE),
                    @ApiResponse(responseCode = "422", description = "`keys` is missing. " + INVALID)
            })
    @RequestBody(required = true, content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = MeasuresBody.class)))
    public List<AdminMeasureResponse> measures(HttpServletRequest request) throws IOException {
        var parameters = parameters(request);
        var keys = parameters.keys();
        if (keys.isEmpty()) {
            throw new InvalidRequestException("Validation failed: keys can't be blank");
        }
        return keys.stream()
                .map(key -> measures.find(key, parameters))
                .flatMap(Optional::stream)
                .toList();
    }

    @PostMapping("/api/v1/admin/retention")
    @PreAuthorize("hasAuthority('SCOPE_admin:read') and hasAuthority('PERMISSION_VIEW_DASHBOARD')")
    @Operation(operationId = "getAdminRetention", summary = "Count how many new accounts keep being used",
            description = """
                    Groups accounts by the day or month they were created in. An account counts in every period up to the \
                    last one it was used in. A longer range is cut to its last\s""" + MAX_RETENTION_DAYS + """
                     days, or\s""" + MAX_RETENTION_MONTHS + """
                     months, as on Mastodon.\s""" + DAYS + """


                    Differences from Mastodon: a missing date gets 422.""",
            externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "admin/retention/#create"),
            responses = {
                    @ApiResponse(responseCode = "200", description = "A cohort for each day or month, oldest first."),
                    @ApiResponse(responseCode = "413", description = TOO_LARGE),
                    @ApiResponse(responseCode = "422", description = """
                            A date is missing or invalid, or `end_at` is before `start_at`.""")
            })
    @RequestBody(required = true, content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = RetentionBody.class)))
    public List<AdminCohortResponse> retention(HttpServletRequest request) throws IOException {
        var parameters = parameters(request);
        var end = parameters.date("end_at");
        var byMonth = "month".equals(parameters.body().get("frequency"));
        var range = parameters.range(byMonth ? end.minusMonths(MAX_RETENTION_MONTHS) : end.minusDays(MAX_RETENTION_DAYS));
        var frequency = byMonth ? "month" : "day";
        return cache.cohorts(List.of(frequency, range), () -> activeAccounts.retention(range, byMonth).stream()
                .map(cohort -> AdminCohortResponse.from(cohort, frequency))
                .toList());
    }

    private MetricsParameters parameters(HttpServletRequest request) throws IOException {
        return new MetricsParameters(json.readAny(request, MAX_BODY_BYTES));
    }

    /**
     * Only documents the body, which is read by hand. The next ones do too.
     */
    @Schema(name = "AdminDimensionsRequest")
    private record DimensionsBody(
            @Schema(allowableValues = {"languages", "sources", "servers", "space_usage", "software_versions", "tag_servers",
                    "tag_languages", "instance_accounts", "instance_languages"})
            List<String> keys,
            @Schema(description = "The first day. At most two years before the last.", example = "2026-01-01")
            String start_at,
            @Schema(description = "The last day.", example = "2026-01-31")
            String end_at,
            @Schema(description = "The most items in each dimension, clamped to 1 through 100.", defaultValue = "100")
            Integer limit,
            TagBody tag_servers,
            TagBody tag_languages,
            ServerBody instance_accounts,
            ServerBody instance_languages) {
    }

    @Schema(name = "AdminMeasuresRequest")
    private record MeasuresBody(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                    allowableValues = {"active_users", "new_users", "interactions", "opened_reports", "resolved_reports",
                            "tag_accounts", "tag_uses", "tag_servers", "instance_accounts", "instance_media_attachments",
                            "instance_reports", "instance_statuses", "instance_follows", "instance_followers"})
            List<String> keys,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                    description = "The first day. At most two years before the last.", example = "2026-01-01")
            String start_at,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The last day.", example = "2026-01-31")
            String end_at,
            TagBody tag_accounts,
            TagBody tag_uses,
            TagBody tag_servers,
            ServerBody instance_accounts,
            ServerBody instance_media_attachments,
            ServerBody instance_reports,
            ServerBody instance_statuses,
            ServerBody instance_follows,
            ServerBody instance_followers) {
    }

    @Schema(name = "AdminRetentionRequest")
    private record RetentionBody(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, example = "2026-01-01") String start_at,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, example = "2026-01-31") String end_at,
            @Schema(allowableValues = {"day", "month"}, defaultValue = "day") String frequency) {
    }

    @Schema(name = "AdminMetricTag", description = "Required with the key of the same name.")
    private record TagBody(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The tag's name.", example = "cats")
            String id) {
    }

    @Schema(name = "AdminMetricServer", description = "Required with the key of the same name.")
    private record ServerBody(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, example = "social.example") String domain,
            @Schema(description = "Whether to count the domain's subdomains too.", defaultValue = "false")
            Boolean include_subdomains) {
    }
}
