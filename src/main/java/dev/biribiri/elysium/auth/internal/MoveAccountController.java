package dev.biribiri.elysium.auth.internal;

import dev.biribiri.elysium.actor.AccountMigrations;
import dev.biribiri.elysium.actor.ProfileService;
import dev.biribiri.elysium.auth.AccountSettings.Refused;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.jspecify.annotations.Nullable;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.UUID;

/**
 * Moves followers to another account. Cancelling the redirect leaves followers there.
 */
@Controller
class MoveAccountController {

    private static final String PAGE = "move-account";

    private final ProfileService profiles;
    private final AccountMigrations migrations;
    private final OwnAccount own;

    MoveAccountController(ProfileService profiles, AccountMigrations migrations, OwnAccount own) {
        this.profiles = profiles;
        this.migrations = migrations;
        this.own = own;
    }

    @GetMapping(SecurityConfig.MOVE_PATH)
    String form(Authentication authentication, Model model) {
        return show(accountId(authentication), model);
    }

    @PostMapping(SecurityConfig.MOVE_PATH)
    String move(
            @RequestParam(required = false) @Nullable String address,
            @RequestParam(required = false) @Nullable String password,
            Authentication authentication,
            Model model,
            HttpServletRequest request,
            HttpServletResponse response) {
        var accountId = accountId(authentication);
        try {
            own.move(accountId, request, password, address);
        } catch (Refused e) {
            e.report(response, model);
            return show(accountId, model);
        }
        return "redirect:" + SecurityConfig.MOVE_PATH;
    }

    @PostMapping(SecurityConfig.MOVE_CANCEL_PATH)
    String cancel(Authentication authentication) {
        migrations.undoLocalMove(accountId(authentication));
        return "redirect:" + SecurityConfig.MOVE_PATH;
    }

    private String show(UUID accountId, Model model) {
        var movedTo = profiles.find(accountId).movedTo();
        model.addAttribute("movedTo", movedTo == null ? null : movedTo.toString());
        model.addAttribute("nextMoveAt", migrations.nextLocalMoveAt(accountId).map(Object::toString).orElse(null));
        model.addAttribute("cooldownDays", AccountMigrations.LOCAL_COOLDOWN.toDays());
        return PAGE;
    }

    /**
     * A logged in user's name is their actor ID: see {@code LocalAccounts.loadUserByUsername}.
     */
    private static UUID accountId(Authentication authentication) {
        return UUID.fromString(authentication.getName());
    }
}
