package dev.biribiri.elysium.auth.internal;

import dev.biribiri.elysium.auth.AccountActionRefusedException;
import dev.biribiri.elysium.auth.Permission;
import dev.biribiri.elysium.auth.Role;
import jakarta.servlet.http.HttpServletResponse;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * The admin pages for defining roles. The security configuration limits them to accounts that can manage roles, and
 * requires a CSRF token. {@link AccountRoles} decides which roles each of them can change, and how.
 */
@Controller
class AdminRolePagesController {

    private static final String PATH = "/admin/roles";
    private static final int DEFAULT_POSITION = 1;

    /**
     * What the color picker shows for a role without a color, since it can't be empty.
     */
    private static final String PICKER_DEFAULT = "#1f6feb";

    private final AccountRoles roles;
    private final LocalAccounts accounts;

    AdminRolePagesController(AccountRoles roles, LocalAccounts accounts) {
        this.roles = roles;
        this.accounts = accounts;
    }

    @GetMapping(PATH)
    String list(Authentication authentication, Model model) {
        return list(authentication, model, new AccountRoles.Draft("", "", DEFAULT_POSITION, true, Set.of()));
    }

    @PostMapping(PATH)
    String create(
            @RequestParam MultiValueMap<String, String> form,
            Authentication authentication,
            Model model,
            HttpServletResponse response) {
        var draft = draft(form);
        try {
            roles.create(self(authentication), draft);
            return "redirect:" + PATH;
        } catch (InvalidRoleException | AccountActionRefusedException e) {
            refuse(e, model, response);
            return list(authentication, model, draft);
        }
    }

    @GetMapping(PATH + "/{id}")
    String edit(@PathVariable String id, Authentication authentication, Model model) {
        var role = find(id);
        return edit(role, authentication, model, new AccountRoles.Draft(
                role.name(), role.color(), role.position(), role.badge(), role.permissions()));
    }

    @PostMapping(PATH + "/{id}")
    String change(
            @PathVariable String id,
            @RequestParam MultiValueMap<String, String> form,
            Authentication authentication,
            Model model,
            HttpServletResponse response) {
        var draft = draft(form);
        try {
            if (!roles.update(self(authentication), id, draft)) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND);
            }
            return "redirect:" + PATH;
        } catch (InvalidRoleException | AccountActionRefusedException e) {
            refuse(e, model, response);
            return edit(find(id), authentication, model, draft);
        }
    }

    /**
     * Someone else may have deleted it already, which is the outcome that was asked for.
     */
    @PostMapping(PATH + "/{id}/delete")
    String delete(
            @PathVariable String id, Authentication authentication, Model model, HttpServletResponse response) {
        try {
            roles.delete(self(authentication), id);
            return "redirect:" + PATH;
        } catch (InvalidRoleException | AccountActionRefusedException e) {
            refuse(e, model, response);
            return edit(id, authentication, model);
        }
    }

    private String list(Authentication authentication, Model model, AccountRoles.Draft draft) {
        var acting = accounts.roleOf(self(authentication));
        var counts = roles.accountCounts();
        model.addAttribute("roles", roles.list().stream()
                .map(role -> new Row(role.id(), role.name(), role.color(), role.position(),
                        counts.getOrDefault(role.id(), 0L), AccountRoles.mayEdit(acting, role)))
                .toList());
        addForm(acting, model, draft, Set.of());
        return "admin-roles";
    }

    private String edit(Role role, Authentication authentication, Model model, AccountRoles.Draft draft) {
        var acting = accounts.roleOf(self(authentication));
        model.addAttribute("role", role);
        model.addAttribute("editable", AccountRoles.mayEdit(acting, role));
        model.addAttribute("deletable", !role.isAdmin() && !role.id().equals(Role.MODERATOR_ID));
        model.addAttribute("accounts", roles.accountCounts().getOrDefault(role.id(), 0L));
        addForm(acting, model, draft, role.permissions());
        return "admin-role";
    }

    /**
     * @param saved the permissions the role has now, which is what's shown for those that can't be changed
     */
    private static void addForm(Role acting, Model model, AccountRoles.Draft draft, Set<Permission> saved) {
        model.addAttribute("name", draft.name());
        var color = Objects.requireNonNullElse(draft.color(), "");
        model.addAttribute("useColor", !color.isEmpty());
        model.addAttribute("color", color.isEmpty() ? PICKER_DEFAULT : color);
        model.addAttribute("position", draft.position());
        model.addAttribute("badge", draft.badge());
        model.addAttribute("minPosition", AccountRoles.MIN_POSITION);
        model.addAttribute("maxPosition", Math.min(AccountRoles.MAX_POSITION, acting.position() - 1));
        model.addAttribute("maxName", AccountRoles.MAX_NAME_LENGTH);
        model.addAttribute("permissions", Arrays.stream(Permission.values())
                .map(permission -> {
                    var held = acting.can(permission);
                    return new Choice(permission.name(), describe(permission),
                            (held ? draft.permissions() : saved).contains(permission), !held);
                })
                .toList());
    }

    private static void refuse(RuntimeException e, Model model, HttpServletResponse response) {
        response.setStatus(HttpStatus.UNPROCESSABLE_CONTENT.value());
        model.addAttribute("error", e.getMessage());
    }

    private static AccountRoles.Draft draft(MultiValueMap<String, String> form) {
        var chosen = form.getOrDefault("permissions", List.of());
        var permissions = EnumSet.noneOf(Permission.class);
        for (var permission : Permission.values()) {
            if (chosen.contains(permission.name())) {
                permissions.add(permission);
            }
        }
        return new AccountRoles.Draft(
                form.getFirst("name"),
                "true".equals(form.getFirst("useColor")) ? form.getFirst("color") : null,
                position(form.getFirst("position")),
                "true".equals(form.getFirst("badge")),
                permissions);
    }

    /**
     * @return 0 for anything but a number, which is refused with the ranks that are allowed
     */
    private static int position(@Nullable String value) {
        try {
            return value == null ? 0 : Integer.parseInt(value.strip());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private Role find(String id) {
        return roles.find(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    private static String describe(Permission permission) {
        return switch (permission) {
            case MANAGE_REPORTS -> "Handle reports, and find and remove posts";
            case MANAGE_USERS -> "Suspend, limit, and disable accounts, and answer sign-ups";
            case DELETE_USER_DATA -> "Permanently delete accounts";
            case MANAGE_TAXONOMIES -> "Review trends";
            case MANAGE_FEDERATION -> "Block, limit, and allow other servers, and choose the bubble timeline's";
            case MANAGE_BLOCKS -> "Block IP addresses, email providers, and email addresses";
            case MANAGE_INVITES -> "Manage invites";
            case MANAGE_RULES -> "Change the server's rules";
            case MANAGE_ANNOUNCEMENTS -> "Manage announcements";
            case MANAGE_SETTINGS -> "Change the server's name, description, icon, and background";
            case MANAGE_CUSTOM_EMOJIS -> "Manage custom emoji";
            case VIEW_DASHBOARD -> "See the server's metrics in apps";
            case VIEW_DEVOPS -> "See, retry, and delete background jobs";
            case MANAGE_ROLES -> "Manage roles that rank below this one, and give them to accounts";
        };
    }

    /**
     * A logged in user's name is their actor ID: see {@link LocalAccounts#loadUserByUsername}.
     */
    private static UUID self(Authentication authentication) {
        return UUID.fromString(authentication.getName());
    }

    record Row(String id, String name, String color, int position, long accounts, boolean editable) {
    }

    /**
     * @param disabled whether whoever's looking doesn't have the permission, so can't change who does
     */
    record Choice(String value, String label, boolean checked, boolean disabled) {
    }
}
