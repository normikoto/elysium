package dev.biribiri.elysium.auth.internal;

import dev.biribiri.elysium.actor.AccountFilter;
import dev.biribiri.elysium.actor.Actor;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.actor.Ids;
import dev.biribiri.elysium.auth.AccountActionRefusedException;
import dev.biribiri.elysium.auth.Permission;
import dev.biribiri.elysium.auth.Role;
import dev.biribiri.elysium.auth.StaffAction;
import dev.biribiri.elysium.moderation.InvalidWarningException;
import dev.biribiri.elysium.moderation.WarningAction;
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

import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * The admin page for suspending, limiting, and deleting accounts, and giving them roles. The security configuration limits it to staff with
 * the permission for each action, and requires a CSRF token. {@link AccountModeration} decides which accounts they can
 * act on.
 */
@Controller
class AdminAccountPagesController {

    private static final String PATH = "/admin/accounts";

    /**
     * What the warning form can do. Removing a status has a page of its own.
     */
    private static final Set<WarningAction> OFFERED = EnumSet.complementOf(EnumSet.of(WarningAction.DELETE_STATUSES));

    private final ActorService actors;
    private final AccountModeration moderation;
    private final LocalAccounts accounts;
    private final AccountRoles accountRoles;

    AdminAccountPagesController(
            ActorService actors, AccountModeration moderation, LocalAccounts accounts, AccountRoles accountRoles) {
        this.actors = actors;
        this.moderation = moderation;
        this.accounts = accounts;
        this.accountRoles = accountRoles;
    }

    @GetMapping(PATH)
    String list(
            @RequestParam(name = "max_id", required = false) @Nullable String maxId,
            @RequestParam(required = false) @Nullable String username,
            Authentication authentication,
            Model model) {
        return page(Ids.parse(maxId).orElse(null), username, authentication, model);
    }

    @PostMapping(PATH + "/{id}/suspend")
    String suspend(@PathVariable String id, Authentication authentication, Model model, HttpServletResponse response) {
        return act(authentication, model, response, acting -> moderation.suspend(parse(id), acting));
    }

    /**
     * @param report the report that this comes of, from the link on its page
     */
    @GetMapping(PATH + "/{id}/warn")
    String warning(@PathVariable String id, @RequestParam(required = false) @Nullable String report, Model model) {
        return warningForm(warnable(id), WarningAction.NONE, "", true, report, model);
    }

    @PostMapping(PATH + "/{id}/warn")
    String warn(
            @PathVariable String id,
            @RequestParam String action,
            @RequestParam(required = false) @Nullable String text,
            @RequestParam(required = false) @Nullable String notify,
            @RequestParam(required = false) @Nullable String report,
            Authentication authentication,
            Model model,
            HttpServletResponse response) {
        var account = warnable(id);
        var chosen = WarningAction.fromValue(action).filter(OFFERED::contains)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST));
        var self = self(authentication);
        var reportId = report == null || report.isEmpty() ? null : parse(report);
        // Acting on an account resolves the report, which acting on accounts alone doesn't allow.
        if (reportId != null && !accounts.roleOf(self).can(Permission.MANAGE_REPORTS)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        try {
            moderation.act(account.id(), new StaffAction(chosen, text, reportId, notify != null), Optional.of(self));
        } catch (AccountActionRefusedException | InvalidWarningException e) {
            response.setStatus(HttpStatus.UNPROCESSABLE_CONTENT.value());
            model.addAttribute("error", e.getMessage());
            return warningForm(account, chosen, text == null ? "" : text, notify != null, report, model);
        }
        return "redirect:" + (reportId == null ? PATH : "/admin/reports/" + reportId);
    }

    private Actor warnable(String id) {
        return actors.findAnyLocalById(parse(id))
                .filter(found -> !found.isDeleted())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    private static String warningForm(
            Actor account, WarningAction action, String text, boolean notify, @Nullable String report, Model model) {
        model.addAttribute("id", account.id());
        model.addAttribute("username", account.username());
        model.addAttribute("action", action.value());
        model.addAttribute("text", text);
        model.addAttribute("notify", notify);
        model.addAttribute("report", report);
        model.addAttribute("maxLength", Warnings.MAX_TEXT_LENGTH);
        return "admin-account-warn";
    }

    @PostMapping(PATH + "/{id}/unsuspend")
    String unsuspend(
            @PathVariable String id, Authentication authentication, Model model, HttpServletResponse response) {
        return act(authentication, model, response, acting -> moderation.unsuspend(parse(id), acting));
    }

    @PostMapping(PATH + "/{id}/limit")
    String limit(@PathVariable String id, Authentication authentication, Model model, HttpServletResponse response) {
        return act(authentication, model, response, acting -> moderation.setLimited(parse(id), true, acting));
    }

    @PostMapping(PATH + "/{id}/unlimit")
    String unlimit(@PathVariable String id, Authentication authentication, Model model, HttpServletResponse response) {
        return act(authentication, model, response, acting -> moderation.setLimited(parse(id), false, acting));
    }

    @PostMapping(PATH + "/{id}/sensitize")
    String sensitize(
            @PathVariable String id, Authentication authentication, Model model, HttpServletResponse response) {
        return act(authentication, model, response, acting -> moderation.setSensitized(parse(id), true, acting));
    }

    @PostMapping(PATH + "/{id}/unsensitize")
    String unsensitize(
            @PathVariable String id, Authentication authentication, Model model, HttpServletResponse response) {
        return act(authentication, model, response, acting -> moderation.setSensitized(parse(id), false, acting));
    }

    @PostMapping(PATH + "/{id}/disable")
    String disable(@PathVariable String id, Authentication authentication, Model model, HttpServletResponse response) {
        return act(authentication, model, response, acting -> moderation.setDisabled(parse(id), true, acting));
    }

    @PostMapping(PATH + "/{id}/enable")
    String enable(@PathVariable String id, Authentication authentication, Model model, HttpServletResponse response) {
        return act(authentication, model, response, acting -> moderation.setDisabled(parse(id), false, acting));
    }

    @PostMapping(PATH + "/{id}/reject-media")
    String rejectMedia(
            @PathVariable String id, Authentication authentication, Model model, HttpServletResponse response) {
        return act(authentication, model, response, acting -> moderation.setMediaRejected(parse(id), true));
    }

    @PostMapping(PATH + "/{id}/allow-media")
    String allowMedia(
            @PathVariable String id, Authentication authentication, Model model, HttpServletResponse response) {
        return act(authentication, model, response, acting -> moderation.setMediaRejected(parse(id), false));
    }

    @PostMapping(PATH + "/{id}/role")
    String giveRole(
            @PathVariable String id,
            @RequestParam String role,
            Authentication authentication,
            Model model,
            HttpServletResponse response) {
        return act(authentication, model, response,
                acting -> accountRoles.assign(acting.orElseThrow(), parse(id), role));
    }

    @GetMapping(PATH + "/{id}/delete")
    String confirmDelete(@PathVariable String id, Model model) {
        var account = actors.findById(parse(id))
                .filter(found -> !found.isDeleted())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        return confirmation(account, model);
    }

    /**
     * Typing the username stops a mistaken click from doing something that can't be undone.
     */
    @PostMapping(PATH + "/{id}/delete")
    String delete(
            @PathVariable String id,
            @RequestParam(required = false) @Nullable String username,
            Authentication authentication,
            Model model,
            HttpServletResponse response) {
        var account = actors.findById(parse(id))
                .filter(found -> !found.isDeleted())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (!account.username().equals(username)) {
            response.setStatus(HttpStatus.UNPROCESSABLE_CONTENT.value());
            model.addAttribute("error", "That doesn't match the username.");
            return confirmation(account, model);
        }
        return act(authentication, model, response, acting -> moderation.delete(account.id(), acting));
    }

    /**
     * @param action is given the account that's acting, so that it can't be acted on by someone it outranks
     */
    private String act(
            Authentication authentication, Model model, HttpServletResponse response, Consumer<Optional<UUID>> action) {
        try {
            action.accept(Optional.of(self(authentication)));
            return "redirect:" + PATH;
        } catch (AccountActionRefusedException e) {
            response.setStatus(HttpStatus.UNPROCESSABLE_CONTENT.value());
            model.addAttribute("error", e.getMessage());
            return page(null, null, authentication, model);
        }
    }

    private String confirmation(Actor account, Model model) {
        model.addAttribute("account", Row.from(account, Role.USER, actors.isLocal(account), false, false, false, false, List.of()));
        return "admin-account-delete";
    }

    private String page(@Nullable UUID maxId, @Nullable String username, Authentication authentication, Model model) {
        var prefix = username == null || username.isBlank() ? null : username.strip();
        var filter = new AccountFilter(null, false, prefix, null, AccountFilter.MAX_LIMIT, maxId, null, null);
        var found = actors.list(filter);
        var ids = found.stream().map(Actor::id).toList();
        var roles = moderation.rolesAmong(ids);
        var mediaRejected = moderation.mediaRejectedAmong(ids);
        var limited = moderation.limitedByAdminAmong(ids);
        var disabled = moderation.disabledAmong(ids);
        var sensitized = moderation.sensitizedAmong(ids);
        var self = self(authentication);
        var viewer = accounts.roleOf(self);
        var assignable = Stream.concat(Stream.of(Role.USER), accountRoles.list().stream())
                .filter(role -> AccountRoles.mayGive(viewer, role))
                .toList();
        model.addAttribute("accounts", found.stream()
                .map(account -> Row.from(account, roles.getOrDefault(account.id(), Role.USER), actors.isLocal(account),
                        mediaRejected.contains(account.id()), limited.contains(account.id()),
                        disabled.contains(account.id()), sensitized.contains(account.id()),
                        actors.isLocal(account) && !account.id().equals(self)
                                ? roleChoices(viewer, roles.getOrDefault(account.id(), Role.USER), assignable)
                                : List.of()))
                .toList());
        model.addAttribute("older", found.size() == filter.limit() ? found.getLast().id() : null);
        model.addAttribute("username", prefix == null ? "" : prefix);
        model.addAttribute("canDelete", viewer.can(Permission.DELETE_USER_DATA));
        return "admin-accounts";
    }

    /**
     * @return the roles the viewer can give an account, and the one it has now, or none if they can't change it
     */
    private static List<RoleChoice> roleChoices(Role viewer, Role current, List<Role> assignable) {
        if (!AccountRoles.mayEdit(viewer, current)) {
            return List.of();
        }
        // The current one can have permissions the viewer lacks, so that they could take it away but not give it.
        return Stream.concat(Stream.of(current), assignable.stream())
                .distinct()
                .map(role -> new RoleChoice(role.id(), role.isUser() ? "No role" : role.name()))
                .toList();
    }

    private static UUID parse(String id) {
        return Ids.parse(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    /**
     * A logged in user's name is their actor ID: see {@link LocalAccounts#loadUserByUsername}.
     */
    private static UUID self(Authentication authentication) {
        return UUID.fromString(authentication.getName());
    }

    /**
     * @param server the account's own server, shown when its address names another domain, since that's the one a domain
     *               block has to name
     * @param role   the name of the account's role, or null for a regular user or a remote account
     * @param roles  what the account's role can be changed to, starting with what it is, or empty if it can't be
     * @param limited whether an admin has limited the account itself, which is what its buttons undo, whatever its server's
     *                block does
     * @param disabled whether an admin has disabled the account's logins
     * @param sensitized whether an admin has had the account's media marked sensitive
     */
    record Row(UUID id, String username, String handle, @Nullable String server, @Nullable String role, boolean local,
               boolean suspended, boolean mediaRejected, boolean limited, boolean disabled, boolean sensitized,
               List<RoleChoice> roles) {

        static Row from(
                Actor account, Role role, boolean local, boolean mediaRejected, boolean limited,
                boolean disabled, boolean sensitized, List<RoleChoice> roles) {
            return new Row(
                    account.id(),
                    account.username(),
                    local ? account.username() : account.address(),
                    local ? null : account.serverNotInAddress(),
                    role.isUser() ? null : role.name(),
                    local,
                    account.isSuspended(),
                    mediaRejected,
                    limited,
                    disabled,
                    sensitized,
                    roles);
        }
    }

    record RoleChoice(String id, String name) {
    }
}
