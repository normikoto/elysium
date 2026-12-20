package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.auth.TokenPrincipal;
import dev.biribiri.elysium.notification.NotificationService;
import dev.biribiri.elysium.push.PushSettings;
import io.swagger.v3.oas.annotations.ExternalDocumentation;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Pleroma's notification settings, which its frontend shows with the account's own {@code pleroma.notification_settings}
 * and changes one at a time.
 */
@RestController
@Tag(name = "Notifications")
public class PleromaNotificationSettingsController {
    private static final Map<String, String> DONE = Map.of("status", "success");

    private final NotificationService notifications;
    private final PushSettings pushSettings;

    PleromaNotificationSettingsController(NotificationService notifications, PushSettings pushSettings) {
        this.notifications = notifications;
        this.pushSettings = pushSettings;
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
                    @ApiResponse(responseCode = "422", description = "The token has no user.")
            })
    public Map<String, String> update(
            @AuthenticationPrincipal TokenPrincipal token,
            @Parameter(description = "Whether to keep out notifications from accounts the user doesn't follow.")
            @RequestParam(name = "block_from_strangers", required = false) @Nullable String blockFromStrangers,
            @Parameter(description = "Whether push notifications leave out who sent them and what they say.")
            @RequestParam(name = "hide_notification_contents", required = false) @Nullable String hideNotificationContents) {
        var user = token.actorId().orElseThrow(InvalidRequestException::requiresUser);
        if (blockFromStrangers != null) {
            notifications.blockStrangers(user, RequestParameters.flag(blockFromStrangers));
        }
        if (hideNotificationContents != null) {
            pushSettings.hideContents(user, RequestParameters.flag(hideNotificationContents));
        }
        return DONE;
    }
}
