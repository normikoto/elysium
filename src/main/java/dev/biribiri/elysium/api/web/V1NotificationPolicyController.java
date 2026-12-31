package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.auth.TokenPrincipal;
import dev.biribiri.elysium.notification.NotificationPolicy;
import dev.biribiri.elysium.notification.NotificationService;
import io.swagger.v3.oas.annotations.ExternalDocumentation;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.parameters.RequestBody;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.jspecify.annotations.Nullable;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

import java.io.IOException;
import java.util.Map;

/**
 * Mastodon's older notification policy, which some clients still only know. It's a view of the one that
 * {@link NotificationPolicyController} serves.
 */
@RestController
@RequestMapping("/api/v1/notifications/policy")
@Tag(name = "Notifications", externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "notifications/"))
public class V1NotificationPolicyController {
    private static final long MAX_BODY_BYTES = 4 * 1024;
    private static final String DESCRIPTION = """
            An older view of the policy at `/api/v2/notifications/policy`, which Mastodon's documentation covers. \
            Each field is true if those notifications are filtered or dropped. The policy for limited accounts isn't included.

            Differences from Mastodon: a private mention that's filtered stays out of conversations until its request \
            is accepted.""";

    private final NotificationService notifications;
    private final JsonBodies json;

    V1NotificationPolicyController(NotificationService notifications, JsonBodies json) {
        this.notifications = notifications;
        this.json = json;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('SCOPE_read:notifications')")
    @Operation(operationId = "getV1NotificationPolicy", summary = "View the notification policy (v1)",
            description = DESCRIPTION + "\n\n" + ApiDocs.NEEDS_USER, deprecated = true,
            externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "notifications/#get-policy"),
            responses = {@ApiResponse(responseCode = "200", description = "The policy, with a summary of the requests waiting."),
                    @ApiResponse(responseCode = "422", description = "The token has no user.")})
    public V1NotificationPolicyResponse get(@AuthenticationPrincipal TokenPrincipal token) {
        var viewer = NotificationRequests.viewer(token);
        return V1NotificationPolicyResponse.from(notifications.policy(viewer), notifications.requestSummary(viewer));
    }

    @PatchMapping(consumes = {MediaType.APPLICATION_FORM_URLENCODED_VALUE, MediaType.MULTIPART_FORM_DATA_VALUE})
    @PreAuthorize("hasAuthority('SCOPE_write:notifications')")
    public V1NotificationPolicyResponse updateFromForm(@AuthenticationPrincipal TokenPrincipal token,
            @RequestParam MultiValueMap<String, String> form) {
        return update(token, form.toSingleValueMap());
    }

    @PatchMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAuthority('SCOPE_write:notifications')")
    // The API docs combine both mappings into one operation, and this replaces what the other one documents.
    @Operation(operationId = "updateV1NotificationPolicy", summary = "Change the notification policy (v1)",
            description = """
                    True filters notifications, and false accepts them. What's left out stays as it is. Unlike on \
                    Mastodon, true leaves notifications that are already dropped as they are, rather than filtering them.

                    """ + DESCRIPTION + "\n\n" + ApiDocs.NEEDS_USER, deprecated = true,
            externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "notifications/#update-the-filtering-policy-for-notifications"),
            responses = {@ApiResponse(responseCode = "200", description = "The policy, with a summary of the requests waiting."),
                    @ApiResponse(responseCode = "413", description = "The body is too large."),
                    @ApiResponse(responseCode = "422", description = "The token has no user, or a value isn't a boolean.")})
    @RequestBody(content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = V1PolicyBody.class)))
    public V1NotificationPolicyResponse updateFromJson(@AuthenticationPrincipal TokenPrincipal token,
            HttpServletRequest request) throws IOException {
        return update(token, json.read(request, MAX_BODY_BYTES));
    }

    private V1NotificationPolicyResponse update(TokenPrincipal token, Map<String, ?> parameters) {
        var viewer = NotificationRequests.viewer(token);
        var change = new NotificationPolicy.FilterChange(filter(parameters, "filter_not_following"),
                filter(parameters, "filter_not_followers"), filter(parameters, "filter_new_accounts"),
                filter(parameters, "filter_private_mentions"), filter(parameters, "filter_bots"));
        return V1NotificationPolicyResponse.from(notifications.changePolicy(viewer, change), notifications.requestSummary(viewer));
    }

    /**
     * @return null for a missing or empty value, which leaves the policy as it is
     */
    private static @Nullable Boolean filter(Map<String, ?> parameters, String name) {
        var value = parameters.get(name);
        return value == null || value.equals("") ? null : RequestParameters.flag(parameters, name);
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    private record V1PolicyBody(
            Boolean filterNotFollowing,
            Boolean filterNotFollowers,
            Boolean filterNewAccounts,
            Boolean filterPrivateMentions,
            Boolean filterBots) {
    }
}
