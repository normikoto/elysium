package dev.biribiri.elysium.auth.internal;

import com.jayway.jsonpath.JsonPath;
import dev.biribiri.elysium.TestAccounts;
import dev.biribiri.elysium.TestOAuth;
import dev.biribiri.elysium.TestcontainersConfiguration;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.auth.AccountActionRefusedException;
import dev.biribiri.elysium.auth.AccountActions;
import dev.biribiri.elysium.auth.Permission;
import dev.biribiri.elysium.auth.Role;
import dev.biribiri.elysium.auth.RoleBadges;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class CustomRolesIntegrationTests {

    private static final String PASSWORD = "a long enough password";
    private static final String ADMIN_SCOPES = "read write admin:read admin:write";
    private static final AtomicInteger next = new AtomicInteger();

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private LocalAccounts accounts;

    @Autowired
    private AccountRoles roles;

    @Autowired
    private ActorService actors;

    @Autowired
    private AccountActions actions;

    @Autowired
    private RoleBadges roleBadges;

    @Autowired
    private JdbcClient jdbc;

    private UUID admin;

    @BeforeEach
    void makeAnAdmin() {
        TestAccounts.makeSureAnAccountExists(actors);
        admin = account(Role.ADMIN_ID).id();
    }

    // Defining roles

    @Test
    void anAdminDefinesARoleAndGivesItFromThePages() throws Exception {
        var session = logIn(account(Role.ADMIN_ID));
        var name = name();
        var helper = account(Role.USER_ID);

        mockMvc.perform(post("/admin/roles").with(csrf()).session(session)
                        .param("name", " " + name + " ")
                        .param("useColor", "true").param("color", "#1F6FEB")
                        .param("position", "20").param("badge", "true")
                        .param("permissions", "MANAGE_REPORTS", "NOT_A_PERMISSION"))
                .andExpect(redirectedUrl("/admin/roles"));
        var role = roles.findByName(name).orElseThrow();
        assertThat(role).isEqualTo(new Role(role.id(), name, "#1f6feb", 20, true, Set.of(Permission.MANAGE_REPORTS)));

        mockMvc.perform(get("/admin/accounts").session(session).param("username", helper.username()))
                .andExpect(content().string(containsString("value=\"" + role.id() + "\"")));
        mockMvc.perform(post("/admin/accounts/" + helper.id() + "/role").with(csrf()).session(session)
                        .param("role", role.id()))
                .andExpect(redirectedUrl("/admin/accounts"));
        assertThat(accounts.roleOf(helper.id())).isEqualTo(role);

        mockMvc.perform(get("/admin/roles").session(session))
                .andExpect(content().string(containsString("background: #1f6feb")))
                .andExpect(content().string(containsString("1 account<")));
        mockMvc.perform(get("/admin/roles/" + role.id()).session(session))
                .andExpect(content().string(containsString("1 account has this role")));
        mockMvc.perform(get("/admin/roles/not-a-role").session(session)).andExpect(status().isNotFound());
    }

    @Test
    void refusesInvalidRolesAndKeepsWhatWasTyped() throws Exception {
        var taken = role(5);
        for (var name : new String[]{"", " ", "x".repeat(31), "a\nb", "ADMIN", "moderator", "User",
                taken.name().toUpperCase(java.util.Locale.ROOT)}) {
            assertThatThrownBy(() -> roles.create(admin, draft(name, "", 5)))
                    .as(name).isInstanceOf(InvalidRoleException.class);
        }
        for (var position : new int[]{-1, 0, 100, 1000}) {
            assertThatThrownBy(() -> roles.create(admin, draft(name(), "", position)))
                    .isInstanceOf(InvalidRoleException.class);
        }
        for (var color : new String[]{"red", "#fff", "#1f6feb;"}) {
            assertThatThrownBy(() -> roles.create(admin, draft(name(), color, 5)))
                    .isInstanceOf(InvalidRoleException.class);
        }
        mockMvc.perform(post("/admin/roles").with(csrf()).session(logIn(account(Role.ADMIN_ID)))
                        .param("name", "Typed name").param("position", "many"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(content().string(containsString("rank has to be from 1 to 99")))
                .andExpect(content().string(containsString("value=\"Typed name\"")));
    }

    @Test
    void onlyAdminsColorCanChange() {
        try {
            roles.update(admin, Role.ADMIN_ID, draft("Boss", "#ff0000", 5));

            var changed = roles.find(Role.ADMIN_ID).orElseThrow();
            assertThat(changed.color()).isEqualTo("#ff0000");
            assertThat(changed.name()).isEqualTo("Admin");
            assertThat(changed.position()).isEqualTo(100);
            assertThat(changed.permissions()).containsExactlyInAnyOrder(Permission.values());
        } finally {
            roles.update(admin, Role.ADMIN_ID, draft("Admin", "", 100));
        }
        assertThatThrownBy(() -> roles.delete(admin, Role.ADMIN_ID)).isInstanceOf(InvalidRoleException.class);
    }

    @Test
    void theModeratorRoleCanChangeButNotBeDeleted() {
        var before = roles.find(Role.MODERATOR_ID).orElseThrow();
        try {
            roles.update(admin, Role.MODERATOR_ID,
                    draft("Janitor", "#00ff00", 30, Permission.MANAGE_REPORTS, Permission.MANAGE_RULES));

            assertThat(roles.find(Role.MODERATOR_ID)).contains(new Role(Role.MODERATOR_ID, "Janitor", "#00ff00", 30, true,
                    Set.of(Permission.MANAGE_REPORTS, Permission.MANAGE_RULES)));
            assertThatThrownBy(() -> roles.delete(admin, Role.MODERATOR_ID)).isInstanceOf(InvalidRoleException.class);
        } finally {
            roles.update(admin, Role.MODERATOR_ID, new AccountRoles.Draft(before.name(), before.color(), before.position(),
                    before.badge(), before.permissions()));
        }
    }

    // Rank

    @Test
    void someoneCanOnlyDefineRolesBelowTheirOwn() {
        var own = role(50, Permission.MANAGE_ROLES, Permission.MANAGE_REPORTS);
        var manager = account(own.id()).id();
        var peer = role(50);
        var above = role(60);
        var below = role(40);

        for (var role : List.of(own, peer, above, roles.find(Role.ADMIN_ID).orElseThrow())) {
            assertThatThrownBy(() -> roles.update(manager, role.id(), draft(role.name(), "", 1)))
                    .isInstanceOf(InvalidRoleException.class);
            assertThatThrownBy(() -> roles.delete(manager, role.id())).isInstanceOf(InvalidRoleException.class);
        }
        assertThatThrownBy(() -> roles.create(manager, draft(name(), "", 50))).isInstanceOf(InvalidRoleException.class);
        assertThatThrownBy(() -> roles.update(manager, below.id(), draft(below.name(), "", 50)))
                .isInstanceOf(InvalidRoleException.class);

        assertThat(roles.update(manager, below.id(), draft(below.name(), "", 49, Permission.MANAGE_REPORTS))).isTrue();
        assertThat(roles.delete(manager, below.id())).isTrue();
    }

    @Test
    void someoneCanNotGivePermissionsTheyLackAndLeavesThoseAsTheyWere() {
        var manager = account(role(50, Permission.MANAGE_ROLES, Permission.MANAGE_REPORTS).id()).id();
        var target = role(10, Permission.MANAGE_SETTINGS, Permission.MANAGE_REPORTS);

        assertThatThrownBy(() -> roles.create(manager, draft(name(), "", 5, Permission.MANAGE_SETTINGS)))
                .isInstanceOf(InvalidRoleException.class);
        assertThatThrownBy(() -> roles.update(manager, target.id(), draft(target.name(), "", 10, Permission.MANAGE_RULES)))
                .isInstanceOf(InvalidRoleException.class);

        roles.update(manager, target.id(), draft(target.name(), "", 10));

        assertThat(roles.find(target.id()).orElseThrow().permissions()).containsExactly(Permission.MANAGE_SETTINGS);
    }

    @Test
    void someoneCanOnlyGiveRolesBelowTheirOwnWithoutMorePermissions() {
        var own = role(50, Permission.MANAGE_ROLES, Permission.MANAGE_REPORTS);
        var manager = account(own.id()).id();
        var below = role(40, Permission.MANAGE_REPORTS);
        var user = account(Role.USER_ID).id();

        for (var refused : List.of(own.id(), role(50).id(), role(5, Permission.MANAGE_SETTINGS).id(), Role.ADMIN_ID,
                "not-a-role")) {
            assertThatThrownBy(() -> roles.assign(manager, user, refused)).isInstanceOf(AccountActionRefusedException.class);
        }
        for (var outOfReach : List.of(admin, account(own.id()).id(), manager)) {
            assertThatThrownBy(() -> roles.assign(manager, outOfReach, Role.USER_ID))
                    .isInstanceOf(AccountActionRefusedException.class);
        }
        assertThat(accounts.roleOf(user)).isEqualTo(Role.USER);

        roles.assign(manager, user, below.id());
        assertThat(accounts.roleOf(user)).isEqualTo(below);
        roles.assign(manager, user, Role.USER_ID);
        assertThat(accounts.roleOf(user)).isEqualTo(Role.USER);
    }

    @Test
    void equalRanksCanNotActOnEachOtherEvenIfTheyManageRoles() {
        var role = role(50, Permission.MANAGE_ROLES, Permission.MANAGE_USERS);
        var one = account(role.id()).id();
        var other = account(role.id()).id();

        assertThatThrownBy(() -> actions.suspend(other, Optional.of(one)))
                .isInstanceOf(AccountActionRefusedException.class)
                .hasMessageContaining("the " + role.name() + " role");
    }

    @Test
    void someoneWhoLostTheirRoleCanNotUseItAnyMore() {
        var user = account(Role.USER_ID).id();

        assertThatThrownBy(() -> roles.create(user, draft(name(), "", 1))).isInstanceOf(AccountActionRefusedException.class);
        assertThatThrownBy(() -> roles.assign(user, admin, Role.USER_ID)).isInstanceOf(AccountActionRefusedException.class);
    }

    @Test
    void twoAdminsDemotingEachOtherLeavesOne() throws Exception {
        var other = account(Role.ADMIN_ID).id();
        var barrier = new CyclicBarrier(2);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var attempts = new ArrayList<Future<Boolean>>();
            for (var pair : List.of(List.of(admin, other), List.of(other, admin))) {
                attempts.add(executor.submit(() -> {
                    barrier.await(30, TimeUnit.SECONDS);
                    try {
                        roles.assign(pair.getFirst(), pair.getLast(), Role.USER_ID);
                        return true;
                    } catch (AccountActionRefusedException e) {
                        return false;
                    }
                }));
            }
            assertThat(List.of(attempts.getFirst().get(30, TimeUnit.SECONDS), attempts.getLast().get(30, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true, false);
        }
        assertThat(List.of(accounts.roleOf(admin).isAdmin(), accounts.roleOf(other).isAdmin()))
                .containsExactlyInAnyOrder(true, false);
    }

    @Test
    void anotherRoleManagerDoesNotMakeTheLastAdminRemovable() {
        jdbc.sql("UPDATE account_credential SET role_id = NULL WHERE actor_id <> :id").param("id", admin).update();
        account(role(99, Permission.values()).id());

        assertThatThrownBy(() -> actions.suspend(admin, Optional.empty()))
                .isInstanceOf(AccountActionRefusedException.class)
                .hasMessageContaining("last admin");
    }

    // Access

    @Test
    void aRoleOpensOnlyWhatItsPermissionsCoverAndChangesApplyStraightAway() throws Exception {
        var role = role(20, Permission.MANAGE_REPORTS);
        var account = account(role.id());
        var session = logIn(account);
        var token = TestOAuth.userToken(mockMvc, account.username(), PASSWORD, ADMIN_SCOPES);

        for (var page : List.of("/admin", "/admin/reports")) {
            mockMvc.perform(get(page).session(session)).andExpect(status().isOk());
        }
        for (var page : List.of("/admin/accounts", "/admin/roles", "/admin/rules")) {
            mockMvc.perform(get(page).session(session)).andExpect(status().isForbidden());
        }
        mockMvc.perform(post("/admin/accounts/" + account.id() + "/role").with(csrf()).session(session)
                .param("role", Role.ADMIN_ID)).andExpect(status().isForbidden());
        api("/api/v1/admin/reports", token, 200);
        api("/api/v1/admin/accounts", token, 403);

        roles.update(admin, role.id(), draft(role.name(), "", 20));

        mockMvc.perform(get("/admin").session(session)).andExpect(status().isForbidden());
        api("/api/v1/admin/reports", token, 403);
    }

    @Test
    void deletingAccountsAndGivingRolesAlsoNeedThePermissionForTheAccountsPage() throws Exception {
        var user = account(Role.USER_ID);
        var path = "/admin/accounts/" + user.id();
        var without = logIn(account(role(20, Permission.MANAGE_ROLES, Permission.DELETE_USER_DATA).id()));
        var with = logIn(account(
                role(20, Permission.MANAGE_ROLES, Permission.DELETE_USER_DATA, Permission.MANAGE_USERS).id()));

        mockMvc.perform(get("/admin/roles").session(without)).andExpect(status().isOk());
        // Refused before the controller, whose own refusal lists the server's accounts.
        mockMvc.perform(post(path + "/role").with(csrf()).session(without).param("role", Role.ADMIN_ID))
                .andExpect(status().isForbidden());
        mockMvc.perform(get(path + "/delete").session(without)).andExpect(status().isForbidden());
        mockMvc.perform(post(path + "/delete").with(csrf()).session(without).param("username", user.username()))
                .andExpect(status().isForbidden());

        mockMvc.perform(post(path + "/role").with(csrf()).session(with).param("role", Role.ADMIN_ID))
                .andExpect(status().isUnprocessableContent());
        mockMvc.perform(post(path + "/delete").with(csrf()).session(with).param("username", user.username()))
                .andExpect(redirectedUrl("/admin/accounts"));
    }

    @Test
    void deletingAccountsThroughTheApiAlsoNeedsThePermissionToManageThem() throws Exception {
        var user = account(Role.USER_ID);
        var path = "/api/v1/admin/accounts/" + user.id();
        var without = account(role(20, Permission.DELETE_USER_DATA).id());
        var with = account(role(20, Permission.DELETE_USER_DATA, Permission.MANAGE_USERS).id());

        mockMvc.perform(delete(path).header("Authorization",
                        "Bearer " + TestOAuth.userToken(mockMvc, without.username(), PASSWORD, ADMIN_SCOPES)))
                .andExpect(status().isForbidden());
        assertThat(actors.findById(user.id()).orElseThrow().isDeleted()).isFalse();

        mockMvc.perform(delete(path).header("Authorization",
                        "Bearer " + TestOAuth.userToken(mockMvc, with.username(), PASSWORD, ADMIN_SCOPES)))
                .andExpect(status().isOk());
        assertThat(actors.findById(user.id()).orElseThrow().isDeleted()).isTrue();
    }

    @Test
    void documentsEveryPermissionAnEndpointNeeds() throws Exception {
        mockMvc.perform(get("/api-docs"))
                .andExpect(jsonPath("$.paths['/api/v1/admin/accounts/{id}'].delete.description")
                        .value(containsString("needs the `manage_users` and `delete_user_data` permissions.")))
                .andExpect(jsonPath("$.paths['/api/v1/admin/accounts/{id}'].delete.security").isNotEmpty());
    }

    @Test
    void addingAPermissionRevokesAppsWithAdminScopesAndRemovingOneDoesNot() throws Exception {
        var role = role(20, Permission.MANAGE_REPORTS, Permission.MANAGE_RULES);
        var account = account(role.id());
        var token = TestOAuth.userToken(mockMvc, account.username(), PASSWORD, ADMIN_SCOPES);
        var plain = TestOAuth.userToken(mockMvc, account.username(), PASSWORD, "read");
        var otherToken = TestOAuth.userToken(mockMvc, account(Role.ADMIN_ID).username(), PASSWORD, ADMIN_SCOPES);

        roles.update(admin, role.id(), draft(role.name(), "", 20, Permission.MANAGE_REPORTS));
        api("/api/v1/admin/reports", token, 200);

        roles.update(admin, role.id(), draft(role.name(), "", 20, Permission.MANAGE_REPORTS, Permission.MANAGE_USERS));
        api("/api/v1/admin/reports", token, 401);
        api("/api/v1/accounts/verify_credentials", plain, 200);
        api("/api/v1/admin/reports", otherToken, 200);
    }

    @Test
    void deletingARoleMakesItsAccountsRegularUsers() throws Exception {
        var role = role(20, Permission.MANAGE_REPORTS);
        var account = account(role.id());

        mockMvc.perform(post("/admin/roles/" + role.id() + "/delete").with(csrf()).session(logIn(account(Role.ADMIN_ID))))
                .andExpect(redirectedUrl("/admin/roles"));

        assertThat(accounts.roleOf(account.id())).isEqualTo(Role.USER);
        assertThat(roles.find(role.id())).isEmpty();
    }

    // Badges

    @Test
    void aLabelShowsABadgeOnceItsUserChoosesAndGivesNoAccess() throws Exception {
        roles.create(admin, draft(name(), "#1f6feb", 1));
        var role = roles.list().stream().filter(found -> found.color().equals("#1f6feb") && found.position() == 1)
                .findFirst().orElseThrow();
        var account = account(role.id());
        var session = logIn(account);

        mockMvc.perform(get("/admin").session(session)).andExpect(status().isForbidden());
        mockMvc.perform(get("/settings").session(session))
                .andExpect(content().string(containsString("Adds the " + role.name() + " badge")))
                .andExpect(content().string(not(containsString("href=\"/admin\""))));
        mockMvc.perform(get("/api/v1/accounts/" + account.id())).andExpect(jsonPath("$.roles").isEmpty());

        roleBadges.setShowsRole(account.id(), true);

        mockMvc.perform(get("/api/v1/accounts/" + account.id()))
                .andExpect(jsonPath("$.roles[0].id").value(role.id()))
                .andExpect(jsonPath("$.roles[0].name").value(role.name()))
                .andExpect(jsonPath("$.roles[0].color").value("#1f6feb"))
                .andExpect(jsonPath("$.pleroma.is_admin").value(false))
                .andExpect(jsonPath("$.pleroma.is_moderator").value(false));
        mockMvc.perform(get("/users/" + account.username()))
                .andExpect(content().string(containsString(role.name() + "</span>")))
                .andExpect(content().string(containsString("background: #1f6feb")));
    }

    @Test
    void aRoleCanKeepItsBadgeHidden() throws Exception {
        var name = name();
        roles.create(admin, new AccountRoles.Draft(name, "", 5, false, Set.of(Permission.MANAGE_REPORTS)));
        var account = account(roles.findByName(name).orElseThrow().id());
        roleBadges.setShowsRole(account.id(), true);

        mockMvc.perform(get("/api/v1/accounts/" + account.id()))
                .andExpect(jsonPath("$.roles").isEmpty())
                .andExpect(jsonPath("$.pleroma.is_moderator").doesNotExist());
        mockMvc.perform(get("/settings").session(logIn(account)))
                .andExpect(content().string(not(containsString("name=\"showRole\""))));
    }

    // Admin API

    @Test
    void theAdminApiDescribesAndFiltersByRole() throws Exception {
        var role = role(20, Permission.MANAGE_REPORTS, Permission.DELETE_USER_DATA);
        var label = role(1);
        var helper = account(role.id());
        var labeled = account(label.id());
        var user = account(Role.USER_ID);
        var token = TestOAuth.userToken(mockMvc, account(Role.ADMIN_ID).username(), PASSWORD, ADMIN_SCOPES);

        mockMvc.perform(get("/api/v1/admin/accounts/" + helper.id()).header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.role.id").value(role.id()))
                .andExpect(jsonPath("$.role.name").value(role.name()))
                .andExpect(jsonPath("$.role.color").value(""))
                .andExpect(jsonPath("$.role.permissions").value("524304"))
                .andExpect(jsonPath("$.role.highlighted").value(true));
        mockMvc.perform(get("/api/v1/admin/accounts/" + user.id()).header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.role.id").value("user"))
                .andExpect(jsonPath("$.role.permissions").value("0"));
        mockMvc.perform(get("/api/v1/admin/accounts/" + admin).header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.role.permissions").value("687611"));

        for (var version : List.of("v1", "v2")) {
            assertThat(listed(version, token, role.id())).containsExactly(helper.id().toString());
            assertThat(listed(version, token, role.id(), label.id()))
                    .containsExactlyInAnyOrder(helper.id().toString(), labeled.id().toString());
            assertThat(listed(version, token, "not-a-role")).isEmpty();
            assertThat(listed(version, token, "user")).contains(user.id().toString()).doesNotContain(helper.id().toString());
        }
        mockMvc.perform(get("/api/v2/admin/accounts").header("Authorization", "Bearer " + token)
                        .param("role_ids[]", role.id(), label.id()))
                .andExpect(header().string("Link", containsString(role.id())))
                .andExpect(header().string("Link", containsString(label.id())));
        var staff = mockMvc.perform(get("/api/v2/admin/accounts").header("Authorization", "Bearer " + token)
                        .param("permissions", "staff").param("limit", "200"))
                .andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<List<String>>read(staff, "$[*].id"))
                .contains(helper.id().toString()).doesNotContain(labeled.id().toString());
    }

    // Helpers

    private record Account(UUID id, String username) {
    }

    private Account account(String roleId) {
        var username = "customrole" + next.incrementAndGet();
        assertThat(accounts.createAccount(username, PASSWORD)).isPresent();
        var id = actors.findLocalByUsername(username).orElseThrow().id();
        accounts.setRole(id, roleId);
        return new Account(id, username);
    }

    private Role role(int position, Permission... permissions) {
        var name = name();
        roles.create(admin, draft(name, "", position, permissions));
        return roles.findByName(name).orElseThrow();
    }

    private static String name() {
        return "Custom " + next.incrementAndGet();
    }

    private static AccountRoles.Draft draft(String name, String color, int position, Permission... permissions) {
        return new AccountRoles.Draft(name, color, position, true, Set.of(permissions));
    }

    private List<String> listed(String version, String token, String... roleIds) throws Exception {
        var body = mockMvc.perform(get("/api/" + version + "/admin/accounts").header("Authorization", "Bearer " + token)
                        .param("role_ids[]", roleIds).param("limit", "200"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$[*].id");
    }

    private void api(String path, String token, int expected) throws Exception {
        mockMvc.perform(get(path).header("Authorization", "Bearer " + token)).andExpect(status().is(expected));
    }

    private MockHttpSession logIn(Account account) throws Exception {
        return TestOAuth.logIn(mockMvc, account.username(), PASSWORD);
    }
}
