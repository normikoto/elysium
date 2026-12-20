package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.auth.TokenPrincipal;
import dev.biribiri.elysium.notification.NotificationService;
import dev.biribiri.elysium.push.PushSettings;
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
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

import java.io.IOException;
import java.util.Map;

/**
 * Pleroma's notification settings, which its frontend shows with the account's own {@code pleroma.notification_settings}
 * and changes one at a time.
 */
@RestController
@Tag(name = "Notifications")
public class PleromaNotificationSettingsController {
    private static final Map<String, String> DONE = Map.of("status", "success");
    private static final int MAX_BODY_BYTES = 4 * 1024;

    private final NotificationService notifications;
    private final PushSettings pushSettings;
    private final JsonBodies json;

    PleromaNotificationSettingsController(NotificationService notifications, PushSettings pushSettings,
                                          JsonBodies json) {
        this.notifications = notifications;
        this.pushSettings = pushSettings;
        this.json = json;
    }

    @PutMapping("/api/pleroma/notification_settings")
    @PreAuthorize("hasAuthority('SCOPE_write:accounts')")
    @Operation(operationId = "updatePleromaNotificationSettings", summary = "Change Pleroma's notification settings",
            description = """
                    Each setting that's left out stays as it is. `block_from_strangers` is a view of the notification \
                    policy's `for_not_following`: turning it on drops notifications from accounts the user doesn't \
                    follow, unless they're already filtered, and turning it off accepts them. Admins' mentions, and \
                    accounts whose requests the user accepted, still get through.

                    """ + ApiDocs.NEEDS_USER,
            externalDocs = @ExternalDocumentation(
                    url = "https://docs.akkoma.dev/stable/development/API/pleroma_api/#apipleromanotification_settings"),
            responses = {
                    @ApiResponse(responseCode = "200", description = "Returns {\"status\":\"success\"}."),
                    @ApiResponse(responseCode = "413", description = "The JSON body exceeds 4 KiB."),
                    @ApiResponse(responseCode = "422", description = "The token has no user, or a setting isn't a boolean.")
            })
    @RequestBody(content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
            schema = @Schema(implementation = NotificationSettingsBody.class)))
    public Map<String, String> update(@AuthenticationPrincipal TokenPrincipal token, HttpServletRequest request)
            throws IOException {
        var user = token.actorId().orElseThrow(InvalidRequestException::requiresUser);
        // Pleroma takes JSON as well as a form or the query, and clients other than pleroma-fe send it.
        var body = json.readAny(request, MAX_BODY_BYTES);
        if (body.get("block_from_strangers") != null) {
            notifications.blockStrangers(user, RequestParameters.flag(body, "block_from_strangers"));
        }
        if (body.get("hide_notification_contents") != null) {
            pushSettings.hideContents(user, RequestParameters.flag(body, "hide_notification_contents"));
        }
        return DONE;
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    private record NotificationSettingsBody(
            @Schema(description = "Whether to keep out notifications from accounts the user doesn't follow.")
            Boolean blockFromStrangers,
            @Schema(description = "Whether push notifications leave out who sent them and what they say.")
            Boolean hideNotificationContents) {
    }
}
