package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.actor.InvalidAppSettingsException;
import dev.biribiri.elysium.actor.InvalidProfileException;
import dev.biribiri.elysium.actor.RemoteActorResolver;
import dev.biribiri.elysium.backup.BackupNotAllowedException;
import dev.biribiri.elysium.content.InvalidBookmarkFolderException;
import dev.biribiri.elysium.content.InvalidFeaturedTagException;
import dev.biribiri.elysium.content.InvalidMediaAttachmentException;
import dev.biribiri.elysium.content.InvalidPostFilterException;
import dev.biribiri.elysium.content.InvalidStatusException;
import dev.biribiri.elysium.content.InvalidVoteException;
import dev.biribiri.elysium.content.QuotedStatusNotFoundException;
import dev.biribiri.elysium.content.ReplyParentNotFoundException;
import dev.biribiri.elysium.graph.InvalidAccountListException;
import dev.biribiri.elysium.graph.InvalidRelationshipFileException;
import dev.biribiri.elysium.moderation.InvalidReportException;
import dev.biribiri.elysium.timeline.MarkerConflictException;
import dev.biribiri.elysium.translation.TranslationLimitException;
import dev.biribiri.elysium.translation.TranslationUnavailableException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import java.util.Map;

/**
 * Handles only these specific exceptions. Catching anything broader would stop scope denials from reaching Spring
 * Security, which turns them into the API's 403 response.
 */
@RestControllerAdvice(assignableTypes = {
        AccountsController.class,
        AnnouncementsController.class,
        AsyncRefreshesController.class,
        BlocksController.class,
        BookmarksController.class,
        DirectoryController.class,
        FavouritesController.class,
        FeaturedTagsController.class,
        FollowRequestsController.class,
        FollowedTagsController.class,
        InstanceController.class,
        InteractionRequestsController.class,
        MutesController.class,
        EndorsementsController.class,
        UserDomainBlocksController.class,
        NotificationsController.class,
        GroupedNotificationsController.class,
        NotificationPolicyController.class,
        V1NotificationPolicyController.class,
        NotificationRequestsController.class,
        ConversationsController.class,
        MarkersController.class,
        MediaController.class,
        PleromaAccountController.class,
        PleromaBackupsController.class,
        PleromaBookmarkFoldersController.class,
        PleromaImportsController.class,
        PleromaNotificationsController.class,
        PleromaTwoFactorController.class,
        PollsController.class,
        PushSubscriptionController.class,
        ReactionsController.class,
        AdminAccountsController.class,
        AdminReportsController.class,
        AdminTrendsController.class,
        AdminMetricsController.class,
        ReportsController.class,
        ScheduledStatusesController.class,
        DomainAllowsController.class,
        DomainBlocksController.class,
        IpBlocksController.class,
        EmailDomainBlocksController.class,
        CanonicalEmailBlocksController.class,
        FiltersController.class,
        ListsController.class,
        V1FiltersController.class,
        ProfileController.class,
        SearchController.class,
        SuggestionsController.class,
        StatusesController.class,
        TranslationsController.class,
        TagsController.class,
        TimelinesController.class,
        TrendsController.class})
class StatusApiErrors {

    @ExceptionHandler
    ResponseEntity<Map<String, String>> markerConflict(MarkerConflictException e) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", e.getMessage()));
    }

    @ExceptionHandler
    ResponseEntity<Map<String, String>> invalidReport(InvalidReportException e) {
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_CONTENT)
                .body(Map.of("error", "Validation failed: " + e.getMessage()));
    }

    @ExceptionHandler({InvalidStatusException.class, InvalidVoteException.class})
    ResponseEntity<Map<String, String>> invalidStatus(RuntimeException e) {
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_CONTENT)
                .body(Map.of("error", "Validation failed: " + e.getMessage()));
    }

    @ExceptionHandler
    ResponseEntity<Map<String, String>> invalidFilter(InvalidPostFilterException e) {
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_CONTENT)
                .body(Map.of("error", "Validation failed: " + e.getMessage()));
    }

    @ExceptionHandler
    ResponseEntity<Map<String, String>> invalidFeaturedTag(InvalidFeaturedTagException e) {
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_CONTENT)
                .body(Map.of("error", "Validation failed: " + e.getMessage()));
    }

    @ExceptionHandler
    ResponseEntity<Map<String, String>> invalidBookmarkFolder(InvalidBookmarkFolderException e) {
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_CONTENT)
                .body(Map.of("error", "Validation failed: " + e.getMessage()));
    }

    @ExceptionHandler
    ResponseEntity<Map<String, String>> invalidList(InvalidAccountListException e) {
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_CONTENT)
                .body(Map.of("error", "Validation failed: " + e.getMessage()));
    }

    @ExceptionHandler
    ResponseEntity<Map<String, String>> backupNotAllowed(BackupNotAllowedException e) {
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_CONTENT).body(Map.of("error", e.getMessage()));
    }

    @ExceptionHandler
    ResponseEntity<Map<String, String>> invalidImport(InvalidRelationshipFileException e) {
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_CONTENT)
                .body(Map.of("error", "Validation failed: " + e.getMessage()));
    }

    @ExceptionHandler
    ResponseEntity<Map<String, String>> invalidMedia(InvalidMediaAttachmentException e) {
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_CONTENT)
                .body(Map.of("error", "Validation failed: " + e.getMessage()));
    }

    @ExceptionHandler
    ResponseEntity<Map<String, String>> invalidRequest(InvalidRequestException e) {
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_CONTENT).body(Map.of("error", e.getMessage()));
    }

    @ExceptionHandler
    ResponseEntity<Map<String, String>> invalidAppSettings(InvalidAppSettingsException e) {
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_CONTENT)
                .body(Map.of("error", "Validation failed: " + e.getMessage()));
    }

    @ExceptionHandler
    ResponseEntity<Map<String, String>> invalidProfile(InvalidProfileException e) {
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_CONTENT).body(Map.of("error", e.getMessage()));
    }

    @ExceptionHandler({RequestTooLargeException.class, MaxUploadSizeExceededException.class})
    ResponseEntity<Map<String, String>> requestTooLarge() {
        return ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE).body(Map.of("error", "Request body is too large"));
    }

    @ExceptionHandler(RemoteActorResolver.ResolveLimitException.class)
    ResponseEntity<Map<String, String>> tooManyLookups(RemoteActorResolver.ResolveLimitException e) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body(Map.of("error", e.getMessage()));
    }

    @ExceptionHandler
    ResponseEntity<Map<String, String>> tooManyTranslations(TranslationLimitException e) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header(HttpHeaders.RETRY_AFTER, e.retryAfterSeconds())
                .body(Map.of("error", e.getMessage()));
    }

    @ExceptionHandler
    ResponseEntity<Map<String, String>> translationUnavailable(TranslationUnavailableException e) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of("error", e.getMessage()));
    }

    @ExceptionHandler(ForbiddenActionException.class)
    ResponseEntity<Map<String, String>> forbidden() {
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("error", "This action is not allowed"));
    }

    @ExceptionHandler({RecordNotFoundException.class, ReplyParentNotFoundException.class,
            QuotedStatusNotFoundException.class})
    ResponseEntity<Map<String, String>> notFound() {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", "Record not found"));
    }
}
