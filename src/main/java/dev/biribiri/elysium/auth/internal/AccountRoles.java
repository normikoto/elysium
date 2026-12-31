package dev.biribiri.elysium.auth.internal;

import dev.biribiri.elysium.auth.AccountActionRefusedException;
import dev.biribiri.elysium.auth.Permission;
import dev.biribiri.elysium.auth.Role;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * The server's roles, and who may change and give them. Nobody can use this to gain a permission or a rank they don't have,
 * for themselves or through another account.
 *
 * <p>Every change takes {@link LocalAccounts#lockRoleManagers}, so that only one happens at a time, and reads the role of
 * whoever asked after that, since it may have just changed.
 */
@Service
class AccountRoles {

    static final int MAX_NAME_LENGTH = 30;
    static final int MIN_POSITION = 1;
    static final int MAX_POSITION = 99;

    private static final Pattern COLOR = Pattern.compile("#[0-9a-f]{6}");
    private static final Set<String> BUILT_IN = Set.of(Role.ADMIN_ID, Role.MODERATOR_ID, Role.USER_ID);

    private final LocalAccounts accounts;
    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;

    AccountRoles(LocalAccounts accounts, JdbcClient jdbc, PlatformTransactionManager transactionManager) {
        this.accounts = accounts;
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(transactionManager);
        // Whatever the database's default is, what's read after waiting for the lock has to include what was committed.
        this.transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    /**
     * What a role should become.
     *
     * @param color null or empty for none
     */
    record Draft(@Nullable String name, @Nullable String color, int position, boolean badge, Set<Permission> permissions) {
    }

    /**
     * @return every role but {@link Role#USER}, highest first
     */
    List<Role> list() {
        return jdbc.sql("SELECT " + RoleRows.COLUMNS + " FROM account_role r ORDER BY r.position DESC, lower(r.name)")
                .query((rs, rowNum) -> RoleRows.read(rs))
                .list();
    }

    Optional<Role> find(String id) {
        return jdbc.sql("SELECT " + RoleRows.COLUMNS + " FROM account_role r WHERE r.id = :id")
                .param("id", id)
                .query((rs, rowNum) -> RoleRows.read(rs))
                .optional();
    }

    /**
     * Finds a role by what someone would type: its name, or a built-in's ID, which works even once it's been renamed.
     * Neither can be mistaken for the other, since no other role can be named after a built-in's ID.
     */
    Optional<Role> findByName(String name) {
        var id = name.toLowerCase(Locale.ROOT);
        if (id.equals(Role.USER_ID)) {
            return Optional.of(Role.USER);
        }
        if (BUILT_IN.contains(id)) {
            return find(id);
        }
        return jdbc.sql("SELECT " + RoleRows.COLUMNS + " FROM account_role r WHERE lower(r.name) = lower(:name)")
                .param("name", name)
                .query((rs, rowNum) -> RoleRows.read(rs))
                .optional();
    }

    /**
     * @return how many accounts have each role, leaving out roles that none do
     */
    Map<String, Long> accountCounts() {
        var counts = new HashMap<String, Long>();
        jdbc.sql("SELECT role_id, count(*) AS accounts FROM account_credential WHERE role_id IS NOT NULL GROUP BY role_id")
                .query((rs, rowNum) -> counts.put(rs.getString("role_id"), rs.getLong("accounts")))
                .list();
        return counts;
    }

    /**
     * @throws InvalidRoleException if the role isn't valid, or would rank too high for who's asking, or have a permission
     *                              they don't
     */
    void create(UUID actingAccount, Draft draft) {
        transaction.executeWithoutResult(status -> {
            var acting = lockActing(actingAccount);
            var id = UUID.randomUUID().toString();
            var name = cleanName(id, draft.name());
            refuseRank(acting, draft.position());
            refuseChanging(acting, draft.permissions());
            jdbc.sql("""
                            INSERT INTO account_role (id, name, color, position, badge, permissions)
                            VALUES (:id, :name, :color, :position, :badge, :permissions)
                            """)
                    .param("id", id)
                    .param("name", name)
                    .param("color", cleanColor(draft.color()))
                    .param("position", draft.position())
                    .param("badge", draft.badge())
                    .param("permissions", names(draft.permissions()))
                    .update();
        });
    }

    /**
     * Changes a role, or only its color if it's Admin. Permissions that who's asking doesn't have stay as they were. Adding
     * any revokes the applications with admin scopes of every account with the role, for the same reason as
     * {@link LocalAccounts#setRole} does.
     *
     * @return whether there's a role with this ID
     * @throws InvalidRoleException as for {@link #create}, or if the role itself ranks too high for who's asking
     */
    boolean update(UUID actingAccount, String id, Draft draft) {
        return Boolean.TRUE.equals(transaction.execute(status -> {
            var acting = lockActing(actingAccount);
            var found = find(id);
            if (found.isEmpty()) {
                return false;
            }
            var role = found.get();
            refuseEditing(acting, role);
            var color = cleanColor(draft.color());
            if (role.isAdmin()) {
                jdbc.sql("UPDATE account_role SET color = :color, updated_at = now() WHERE id = :id")
                        .param("color", color)
                        .param("id", id)
                        .update();
                return true;
            }
            var name = cleanName(id, draft.name());
            refuseRank(acting, draft.position());
            var added = new HashSet<>(draft.permissions());
            added.removeAll(role.permissions());
            refuseChanging(acting, added);
            var permissions = new HashSet<>(draft.permissions());
            // The form can't send the ones it shows disabled, so leaving one out doesn't ask to remove it.
            role.permissions().stream().filter(permission -> !acting.can(permission)).forEach(permissions::add);
            jdbc.sql("""
                            UPDATE account_role
                            SET name = :name, color = :color, position = :position, badge = :badge,
                                permissions = :permissions, updated_at = now()
                            WHERE id = :id
                            """)
                    .param("name", name)
                    .param("color", color)
                    .param("position", draft.position())
                    .param("badge", draft.badge())
                    .param("permissions", names(permissions))
                    .param("id", id)
                    .update();
            if (!added.isEmpty()) {
                accounts.revokeAdminGrantsOfRole(id);
            }
            return true;
        }));
    }

    /**
     * Deletes a custom role, which makes its accounts regular users.
     *
     * @return whether there was a role with this ID
     * @throws InvalidRoleException if it's built in, or ranks too high for who's asking
     */
    boolean delete(UUID actingAccount, String id) {
        return Boolean.TRUE.equals(transaction.execute(status -> {
            accounts.lockRoleManagers();
            var affected = new HashSet<>(jdbc.sql("SELECT actor_id FROM account_credential WHERE role_id = :id")
                    .param("id", id)
                    .query(UUID.class)
                    .list());
            affected.add(actingAccount);
            // Together, since locking one and then the others could deadlock with an action that locks them in order.
            var acting = refuseUnlessManager(accounts.lockRoles(affected).get(actingAccount));
            var role = find(id);
            if (role.isEmpty()) {
                return false;
            }
            if (BUILT_IN.contains(id)) {
                throw new InvalidRoleException("Built-in roles can't be deleted.");
            }
            refuseEditing(acting, role.get());
            jdbc.sql("DELETE FROM account_role WHERE id = :id").param("id", id).update();
            return true;
        }));
    }

    /**
     * Gives an account a role, or makes it a regular user. Giving it the one it has changes nothing.
     *
     * @param roleId {@link Role#USER_ID} for a regular user
     * @throws AccountActionRefusedException if the role or the account's current one ranks too high for who's asking, or the
     *                                       role has a permission they don't, or the account is their own, has no password, or
     *                                       is the server's last admin
     */
    void assign(UUID actingAccount, UUID accountId, String roleId) {
        if (actingAccount.equals(accountId)) {
            throw new AccountActionRefusedException("You can't change your own role.");
        }
        transaction.executeWithoutResult(status -> {
            accounts.lockRoleManagers();
            var roles = accounts.lockRoles(List.of(actingAccount, accountId));
            var acting = refuseUnlessManager(roles.get(actingAccount));
            var current = roles.get(accountId);
            if (current == null) {
                throw new AccountActionRefusedException("That account has no password, so it can't have a role.");
            }
            if (!acting.outranks(current)) {
                throw AccountModeration.outranked(current);
            }
            if (current.id().equals(roleId)) {
                return;
            }
            var role = roleId.equals(Role.USER_ID) ? Role.USER : find(roleId).orElseThrow(
                    () -> new AccountActionRefusedException("That role doesn't exist any more."));
            if (!mayGive(acting, role)) {
                throw new AccountActionRefusedException("You can only give roles that rank below yours, and that have no "
                        + "permissions yours doesn't.");
            }
            if (accounts.isLastAdmin(accountId)) {
                throw new AccountActionRefusedException(
                        "This server's last admin can't lose the role. Choose another admin first.");
            }
            accounts.setRole(accountId, roleId);
        });
    }

    /**
     * Whether someone with a role may give another account this one. Rank alone isn't enough, since a role that ranks lower
     * can still have a permission theirs doesn't, which they could then use through the other account.
     */
    static boolean mayGive(Role acting, Role role) {
        return acting.can(Permission.MANAGE_ROLES) && acting.outranks(role)
                && acting.permissions().containsAll(role.permissions());
    }

    /**
     * Whether someone with a role may change this one, which for Admin is only its color.
     */
    static boolean mayEdit(Role acting, Role role) {
        return acting.can(Permission.MANAGE_ROLES) && acting.outranks(role);
    }

    private Role lockActing(UUID actingAccount) {
        accounts.lockRoleManagers();
        return refuseUnlessManager(accounts.lockRoles(List.of(actingAccount)).get(actingAccount));
    }

    /**
     * The security configuration has checked this, but the role can have changed while waiting for the lock.
     */
    private static Role refuseUnlessManager(@Nullable Role acting) {
        if (acting == null || !acting.can(Permission.MANAGE_ROLES)) {
            throw new AccountActionRefusedException("Your role doesn't let you manage roles any more.");
        }
        return acting;
    }

    private static void refuseEditing(Role acting, Role role) {
        if (!mayEdit(acting, role)) {
            throw new InvalidRoleException("You can only change roles that rank below yours.");
        }
    }

    private static void refuseRank(Role acting, int position) {
        if (position < MIN_POSITION || position > MAX_POSITION) {
            throw new InvalidRoleException("A role's rank has to be from %d to %d.".formatted(MIN_POSITION, MAX_POSITION));
        }
        if (position >= acting.position()) {
            throw new InvalidRoleException("A role has to rank below yours, which is %d.".formatted(acting.position()));
        }
    }

    private static void refuseChanging(Role acting, Set<Permission> permissions) {
        if (!acting.permissions().containsAll(permissions)) {
            throw new InvalidRoleException("You can't give a role permissions that yours doesn't have.");
        }
    }

    private String cleanName(String id, @Nullable String name) {
        var cleaned = Objects.requireNonNullElse(name, "").strip();
        if (cleaned.isEmpty()) {
            throw new InvalidRoleException("A role needs a name.");
        }
        if (cleaned.length() > MAX_NAME_LENGTH) {
            throw new InvalidRoleException("Names can't be longer than %d characters.".formatted(MAX_NAME_LENGTH));
        }
        // An unpaired surrogate can't be stored, and is only seen as a code point when it has no pair.
        if (cleaned.codePoints().anyMatch(point -> Character.isISOControl(point)
                || Character.getType(point) == Character.SURROGATE)) {
            throw new InvalidRoleException("Names can't contain invalid characters.");
        }
        var lower = cleaned.toLowerCase(Locale.ROOT);
        if (BUILT_IN.contains(lower) && !lower.equals(id)) {
            throw new InvalidRoleException("Only the built-in role can have that name.");
        }
        var taken = jdbc.sql("SELECT EXISTS (SELECT 1 FROM account_role WHERE lower(name) = lower(:name) AND id <> :id)")
                .param("name", cleaned)
                .param("id", id)
                .query(Boolean.class)
                .single();
        if (taken) {
            throw new InvalidRoleException("Another role already has that name.");
        }
        return cleaned;
    }

    private static String cleanColor(@Nullable String color) {
        var cleaned = Objects.requireNonNullElse(color, "").strip().toLowerCase(Locale.ROOT);
        if (!cleaned.isEmpty() && !COLOR.matcher(cleaned).matches()) {
            throw new InvalidRoleException("Colors have to look like #1f6feb.");
        }
        return cleaned;
    }

    private static String[] names(Set<Permission> permissions) {
        // In the enum's order, so that the same permissions are always stored the same way.
        var ordered = EnumSet.noneOf(Permission.class);
        ordered.addAll(permissions);
        return ordered.stream().map(Permission::name).toArray(String[]::new);
    }
}
