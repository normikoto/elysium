package dev.biribiri.elysium.backup.internal;

import dev.biribiri.elysium.actor.Ids;
import dev.biribiri.elysium.backup.BackupNotAllowedException;
import dev.biribiri.elysium.backup.Backups;
import jakarta.servlet.http.HttpServletResponse;
import org.jspecify.annotations.Nullable;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.UUID;

/**
 * Lets someone back up their account and download the archive. Apps can start a backup through Pleroma's API, but link here
 * to download it. Every page under {@code /settings} needs a login and a CSRF token, through the security configuration.
 */
@Controller
class BackupPagesController {

    private final Backups backups;

    BackupPagesController(Backups backups) {
        this.backups = backups;
    }

    @GetMapping(Backups.PATH)
    String show(@RequestParam(required = false) @Nullable String started, Authentication authentication, Model model) {
        model.addAttribute("started", started != null);
        return page(accountId(authentication), model);
    }

    @PostMapping(Backups.PATH)
    String start(Authentication authentication, Model model, HttpServletResponse response) {
        var accountId = accountId(authentication);
        try {
            backups.start(accountId);
        } catch (BackupNotAllowedException e) {
            response.setStatus(HttpStatus.UNPROCESSABLE_CONTENT.value());
            model.addAttribute("started", false);
            model.addAttribute("error", e.getMessage());
            return page(accountId, model);
        }
        return "redirect:" + Backups.PATH + "?started";
    }

    /**
     * Another account's backup is answered as if it didn't exist.
     */
    @GetMapping(Backups.PATH + "/{id}")
    ResponseEntity<Resource> download(@PathVariable String id, Authentication authentication) {
        return Ids.parse(id)
                .flatMap(backupId -> backups.findFile(accountId(authentication), backupId))
                .map(found -> ResponseEntity.ok()
                        .contentType(MediaType.parseMediaType("application/zip"))
                        .header(HttpHeaders.CONTENT_DISPOSITION,
                                ContentDisposition.attachment().filename(found.fileName()).build().toString())
                        .<Resource>body(new FileSystemResource(found.file())))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    private String page(UUID accountId, Model model) {
        model.addAttribute("backups", backups.list(accountId));
        model.addAttribute("unfinished", backups.isUnfinished(accountId));
        model.addAttribute("nextAllowedAt", backups.nextAllowedAt(accountId).orElse(null));
        return "backups";
    }

    /**
     * A logged in user's name is their actor ID.
     */
    private static UUID accountId(Authentication authentication) {
        return UUID.fromString(authentication.getName());
    }
}
