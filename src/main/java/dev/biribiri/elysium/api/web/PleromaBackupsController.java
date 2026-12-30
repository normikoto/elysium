package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.actor.InstanceProperties;
import dev.biribiri.elysium.auth.TokenPrincipal;
import dev.biribiri.elysium.backup.Backups;
import io.swagger.v3.oas.annotations.ExternalDocumentation;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * Pleroma's API for backing up an account, which pleroma-fe uses, since Mastodon has none. Starting a backup only needs a
 * read scope, as on Pleroma, since it changes nothing but the list of backups.
 */
@RestController
@RequestMapping("/api/v1/pleroma/backups")
@Tag(name = "Backups", description = "Archives of a user's account, as on Pleroma.",
        externalDocs = @ExternalDocumentation(url = PleromaBackupsController.DOCS))
public class PleromaBackupsController {

    static final String DOCS = "https://docs.akkoma.dev/stable/development/API/pleroma_api/";

    private static final String DOWNLOADING = """
            A token can't download a backup. Open its `url` in the user's browser, which asks them to log in to the \
            website if they aren't already. Backups are deleted after a while, 7 days unless an admin changes it, or once \
            a newer one is complete.

            """ + ApiDocs.NEEDS_USER;

    private final Backups backups;
    private final InstanceProperties instance;

    PleromaBackupsController(Backups backups, InstanceProperties instance) {
        this.backups = backups;
        this.instance = instance;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('SCOPE_read:backups')")
    @Operation(
            operationId = "listBackups",
            summary = "List the user's backups",
            description = "Newest first.\n\n" + DOWNLOADING,
            externalDocs = @ExternalDocumentation(url = DOCS),
            responses = {
                    @ApiResponse(responseCode = "200", description = "The backups."),
                    @ApiResponse(responseCode = "422", description = "The token does not identify a user.")
            })
    public List<BackupResponse> list(@AuthenticationPrincipal TokenPrincipal token) {
        return list(viewer(token));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('SCOPE_read:backups')")
    @Operation(
            operationId = "createBackup",
            summary = "Start a backup",
            description = """
                    The backup is made in the background. A user can start one every 7 days, unless an admin changes it, \
                    not counting any that failed.

                    """ + DOWNLOADING,
            externalDocs = @ExternalDocumentation(url = DOCS),
            responses = {
                    @ApiResponse(responseCode = "200", description = "The user's backups, with the new one first."),
                    @ApiResponse(responseCode = "422", description = """
                            The user's last backup is unfinished or too recent, or the token has no user. Pleroma answers \
                            400.""")
            })
    public List<BackupResponse> create(@AuthenticationPrincipal TokenPrincipal token) {
        var viewer = viewer(token);
        backups.start(viewer);
        return list(viewer);
    }

    private List<BackupResponse> list(UUID viewer) {
        return backups.list(viewer).stream().map(backup -> BackupResponse.from(backup, instance)).toList();
    }

    private static UUID viewer(TokenPrincipal token) {
        return token.actorId().orElseThrow(InvalidRequestException::requiresUser);
    }
}
