package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.auth.TokenPrincipal;
import dev.biribiri.elysium.notification.NotificationService;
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
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

import java.io.IOException;
import java.util.List;

/**
 * Pleroma's way of marking notifications as seen, which Pleroma and Akkoma clients use instead of markers.
 */
@RestController
@Tag(name = "Notifications")
public class PleromaNotificationsController {
    private static final long MAX_BODY_BYTES = 4 * 1024;

    private final NotificationService notifications;
    private final NotificationResponses responses;
    private final JsonBodies json;

    PleromaNotificationsController(NotificationService notifications, NotificationResponses responses, JsonBodies json) {
        this.notifications = notifications;
        this.responses = responses;
        this.json = json;
    }

    @PostMapping("/api/v1/pleroma/notifications/read")
    @PreAuthorize("hasAuthority('SCOPE_write:notifications')")
    @Operation(operationId = "markNotificationsAsSeen", summary = "Mark notifications as seen",
            description = """
                    With `id`, marks that one notification as seen and returns it. The marker stays where it is, and \
                    unread counts leave the notification out. pleroma-fe does this when a notification is clicked.

                    With `max_id`, moves the notifications marker forward to it, so that it and everything older is \
                    seen and no longer counted as unread. A marker already at or past it stays where it is. `id` is used \
                    when both are given, as on Pleroma.

                    Any notification ID is accepted, as with markers, as a string or a number.

                    """ + ApiDocs.NEEDS_USER,
            externalDocs = @ExternalDocumentation(url = "https://docs.akkoma.dev/stable/development/API/differences_in_mastoapi_responses/#notifications"),
            responses = {
                    @ApiResponse(responseCode = "200", description = """
                            With `id`, the notification. With `max_id`, the notifications this made seen, newest first, \
                            and at most 80, or none if the marker didn't move.""",
                            content = @Content(schema = @Schema(oneOf = {NotificationResponse.class, NotificationResponse[].class}))),
                    @ApiResponse(responseCode = "404", description = "`id` isn't one of the user's notifications."),
                    @ApiResponse(responseCode = "413", description = "The body is larger than 4 KiB."),
                    @ApiResponse(responseCode = "422", description = """
                            Neither `id` nor `max_id` is given, the one used isn't a notification ID, or the token has \
                            no user.""")
            })
    @RequestBody(content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ReadBody.class)))
    public Object read(@AuthenticationPrincipal TokenPrincipal token, HttpServletRequest request) throws IOException {
        var viewer = NotificationRequests.viewer(token);
        var parameters = json.readAny(request, MAX_BODY_BYTES);
        var id = parameters.get("id");
        if (id != null) {
            long notificationId = NotificationRequests.notificationId(id)
                    .orElseThrow(() -> new InvalidRequestException("Validation failed: id must be a notification ID"));
            var notification = notifications.see(viewer, notificationId).orElseThrow(RecordNotFoundException::new);
            return responses.notifications(viewer, List.of(notification)).stream().findFirst()
                    .orElseThrow(RecordNotFoundException::new);
        }
        var maxId = parameters.get("max_id");
        if (maxId == null) throw new InvalidRequestException("Validation failed: id or max_id is required");
        long position = NotificationRequests.notificationId(maxId)
                .orElseThrow(() -> new InvalidRequestException("Validation failed: max_id must be a notification ID"));
        return responses.notifications(viewer, notifications.seeUpTo(viewer, position, PageLimits.MAX_NOTIFICATIONS));
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    private record ReadBody(String id, String maxId) {
    }
}
