package dev.biribiri.elysium.moderation.internal;

import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.actor.Ids;
import dev.biribiri.elysium.content.ModeratedStatus;
import dev.biribiri.elysium.content.ModeratedStatuses;
import dev.biribiri.elysium.content.Status;
import dev.biribiri.elysium.content.StatusService;
import dev.biribiri.elysium.moderation.InvalidWarningException;
import dev.biribiri.elysium.moderation.Warnings;
import jakarta.servlet.http.HttpServletResponse;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * The admin page for removing statuses that break the rules, and warning their authors, which is why it's here rather than
 * in {@code content}. Everything under {@code /admin} is limited to admins and needs
 * a CSRF token, through the security configuration.
 */
@Controller
class StatusRemovalPagesController {

    private static final String PATH = "/admin/statuses";

    private final StatusService statuses;
    private final ModeratedStatuses rows;
    private final ActorService actors;
    private final Warnings warnings;

    StatusRemovalPagesController(StatusService statuses, ModeratedStatuses rows, ActorService actors,
                                 Warnings warnings) {
        this.actors = actors;
        this.warnings = warnings;
        this.statuses = statuses;
        this.rows = rows;
    }

    @GetMapping(PATH)
    String find(@RequestParam(required = false) @Nullable String q,
                @RequestParam(required = false) @Nullable String removed, Model model, HttpServletResponse response) {
        model.addAttribute("q", q == null ? "" : q);
        model.addAttribute("removed", removed != null);
        var found = statuses.findForModeration(q).flatMap(this::row);
        if (q != null && !q.isBlank() && found.isEmpty()) {
            response.setStatus(HttpStatus.NOT_FOUND.value());
            model.addAttribute("error", "No status was found with that URL or ID.");
        }
        model.addAttribute("status", found.orElse(null));
        return "admin-statuses";
    }

    /**
     * Removing can't be undone, and for a local status reaches other servers, so it's confirmed on a page of its own.
     */
    @GetMapping(PATH + "/{id}/remove")
    String confirm(@PathVariable String id, Authentication authentication, Model model) {
        return confirmation(parse(id), self(authentication), "", false, model);
    }

    /**
     * A status that's gone meanwhile, whoever removed it, is the outcome that was asked for, and its author isn't warned.
     */
    @PostMapping(PATH + "/{id}/remove")
    String remove(@PathVariable String id, @RequestParam(required = false) @Nullable String text,
                  @RequestParam(required = false) @Nullable String warn, Authentication authentication, Model model,
                  HttpServletResponse response) {
        var statusId = parse(id);
        var self = self(authentication);
        String message;
        try {
            message = Warnings.cleanText(text);
            if (warn == null && !message.isEmpty()) {
                throw new InvalidWarningException("To send the message, choose to warn the author too.");
            }
        } catch (InvalidWarningException e) {
            // Before removing anything, since there's no status left to warn about once it's removed.
            response.setStatus(HttpStatus.UNPROCESSABLE_CONTENT.value());
            model.addAttribute("error", e.getMessage());
            return confirmation(statusId, self, text == null ? "" : text, warn != null, model);
        }
        // Removing deletes files once its own transaction commits, so the warning can't be part of that transaction.
        statuses.remove(statusId, self)
                .filter(removed -> warn != null && isWarnable(removed, self))
                .ifPresent(removed -> warnings.issueForRemoved(removed, self, message));
        return "redirect:" + PATH + "?removed";
    }

    private String confirmation(UUID id, UUID self, String text, boolean warn, Model model) {
        var found = statuses.findForModeration(id.toString())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        model.addAttribute("status", row(found).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND)));
        model.addAttribute("warnable", isWarnable(found, self));
        model.addAttribute("text", text);
        model.addAttribute("warn", warn);
        model.addAttribute("maxLength", Warnings.MAX_TEXT_LENGTH);
        return "admin-status-remove";
    }

    /**
     * Only accounts here can be told, and nobody needs to warn themselves.
     */
    private boolean isWarnable(Status status, UUID self) {
        return !status.actorId().equals(self)
                && actors.findAnyLocalById(status.actorId()).filter(author -> !author.isDeleted()).isPresent();
    }

    private static UUID parse(String id) {
        return Ids.parse(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    /**
     * Admins see only what anyone could, so that removing statuses doesn't mean reading followers-only or direct ones.
     */
    private Optional<ModeratedStatus> row(Status status) {
        return rows.rows(List.of(status), false).stream().findFirst();
    }

    /**
     * A logged in user's name is their actor ID.
     */
    private static UUID self(Authentication authentication) {
        return UUID.fromString(authentication.getName());
    }
}
