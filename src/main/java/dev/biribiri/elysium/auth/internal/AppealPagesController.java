package dev.biribiri.elysium.auth.internal;

import dev.biribiri.elysium.actor.Actor;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.actor.Ids;
import dev.biribiri.elysium.auth.AccountActionRefusedException;
import dev.biribiri.elysium.moderation.AccountWarning;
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
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The admin page for deciding on appeals of warnings. {@link AccountModeration} decides whose appeals someone can answer.
 */
@Controller
class AppealPagesController {

    static final String PATH = "/admin/appeals";
    /** Deciding on these brings up the next ones. */
    private static final int PAGE_SIZE = 100;

    private final Warnings warnings;
    private final AccountModeration moderation;
    private final ActorService actors;

    AppealPagesController(Warnings warnings, AccountModeration moderation, ActorService actors) {
        this.warnings = warnings;
        this.moderation = moderation;
        this.actors = actors;
    }

    @GetMapping(PATH)
    String list(Model model) {
        var waiting = warnings.listWaiting(PAGE_SIZE);
        var accounts = actors.findByIds(waiting.stream()
                        .flatMap(warning -> Stream.of(warning.targetId(), warning.issuedBy()))
                        .filter(Objects::nonNull).distinct().toList()).stream()
                .collect(Collectors.toMap(Actor::id, Function.identity()));
        model.addAttribute("appeals", waiting.stream()
                .filter(warning -> accounts.containsKey(warning.targetId()))
                .map(warning -> Row.from(warning, accounts))
                .toList());
        return "admin-appeals";
    }

    @PostMapping(PATH + "/{id}/approve")
    String approve(@PathVariable String id, Authentication authentication, Model model, HttpServletResponse response) {
        return decide(id, true, authentication, model, response);
    }

    @PostMapping(PATH + "/{id}/reject")
    String reject(@PathVariable String id, Authentication authentication, Model model, HttpServletResponse response) {
        return decide(id, false, authentication, model, response);
    }

    private String decide(
            String id, boolean approve, Authentication authentication, Model model, HttpServletResponse response) {
        var warningId = Ids.parse(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        String error;
        try {
            // A logged in user's name is their actor ID.
            if (moderation.decideAppeal(warningId, approve, UUID.fromString(authentication.getName()))) {
                return "redirect:" + PATH;
            }
            error = "That appeal isn't waiting any more.";
        } catch (AccountActionRefusedException e) {
            error = e.getMessage();
        }
        response.setStatus(HttpStatus.UNPROCESSABLE_CONTENT.value());
        model.addAttribute("error", error);
        return list(model);
    }

    /**
     * @param issuedBy who gave the warning, or null once their account is gone
     */
    record Row(UUID id, String username, String action, String warnedAt, @Nullable String issuedBy, String text,
               String appeal, String appealedAt) {

        static Row from(AccountWarning warning, Map<UUID, Actor> accounts) {
            var target = Objects.requireNonNull(accounts.get(warning.targetId()), "The target was found");
            var issuer = warning.issuedBy() == null ? null : accounts.get(warning.issuedBy());
            var appeal = Objects.requireNonNull(warning.appeal(), "Only warnings with appeals are listed");
            return new Row(warning.id(), target.username(), WarningWording.label(warning),
                    WarningWording.format(warning.createdAt()), issuer == null ? null : issuer.username(),
                    warning.text(), appeal.text(), WarningWording.format(appeal.createdAt()));
        }
    }
}
