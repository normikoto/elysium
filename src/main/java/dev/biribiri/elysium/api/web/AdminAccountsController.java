package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.actor.Actor;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.actor.IdPage;
import dev.biribiri.elysium.actor.InstanceProperties;
import dev.biribiri.elysium.auth.AccountActionRefusedException;
import dev.biribiri.elysium.auth.AccountActions;
import dev.biribiri.elysium.auth.AdminAccountFilter;
import dev.biribiri.elysium.auth.AdminAccountFilter.Status;
import dev.biribiri.elysium.auth.AdminAccountSearch;
import dev.biribiri.elysium.auth.PendingAccount;
import dev.biribiri.elysium.auth.Permission;
import dev.biribiri.elysium.auth.StaffAction;
import dev.biribiri.elysium.auth.TokenPrincipal;
import dev.biribiri.elysium.moderation.InvalidWarningException;
import dev.biribiri.elysium.moderation.Report;
import dev.biribiri.elysium.moderation.Reports;
import dev.biribiri.elysium.moderation.WarningAction;
import dev.biribiri.elysium.moderation.Warnings;
import io.swagger.v3.oas.annotations.ExternalDocumentation;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.parameters.RequestBody;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Follows Mastodon's admin API for accounts, as far as what's here can. An account can be suspended, limited, or have its
 * logins disabled, and doesn't have to be suspended before it's deleted. Sign-ups waiting for approval are shown as the
 * accounts they'd become.
 */
@RestController
@Tag(name = "Admin: accounts", description = """
        Listing, suspending, limiting, disabling, and deleting accounts, and approving sign-ups. Needs the token of an \
        account whose role can manage accounts, or delete them for deleting.""",
        externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "admin/accounts/"))
public class AdminAccountsController {

    static final String PATH = "/api/v1/admin/accounts";
    static final String V2_PATH = "/api/v2/admin/accounts";

    private static final long MAX_BODY_BYTES = 16 * 1024;

    /**
     * Mastodon's v1 flags for each status. When more than one is given, the last of these wins, as on Mastodon.
     */
    private static final Map<String, Status> V1_STATUSES =
            statuses("active", "pending", "disabled", "sensitized", "silenced", "suspended");

    /**
     * Mastodon's v2 values for {@code status}, which leave out {@code sensitized}.
     */
    private static final Map<String, Status> V2_STATUSES = statuses("active", "pending", "disabled", "silenced", "suspended");

    private static final String ANSWERED = "That sign-up isn't waiting any more.";

    private static final String LIMIT_DESCRIPTION = "Maximum number of results. Values outside 1 to "
            + PageLimits.MAX_ADMIN_ACCOUNTS + " are clamped to them.";

    private final ActorService actors;
    private final AccountActions accounts;
    private final AdminAccountSearch search;
    private final InstanceProperties instance;
    private final JsonBodies json;
    private final AdminAccountResponses adminResponses;
    private final Reports reports;

    AdminAccountsController(
            ActorService actors,
            AccountActions accounts,
            AdminAccountSearch search,
            InstanceProperties instance,
            JsonBodies json,
            AdminAccountResponses adminResponses,
            Reports reports) {
        this.reports = reports;
        this.actors = actors;
        this.accounts = accounts;
        this.search = search;
        this.instance = instance;
        this.json = json;
        this.adminResponses = adminResponses;
    }

    @GetMapping(PATH)
    @PreAuthorize("hasAuthority('SCOPE_admin:read:accounts') and hasAuthority('PERMISSION_MANAGE_USERS')")
    @Operation(
            operationId = "listAdminAccounts",
            summary = "List accounts",
            description = """
                    Differences from Mastodon: with no filters, this lists every account, local and remote, whatever \
                    its status. `pending` lists sign-ups waiting for approval instead of accounts. `ip` is \
                    ignored. Accounts are ordered by their IDs, which are random, rather than by age, from \
                    highest to lowest, and the cursors follow that order. Deleted accounts aren't listed.""",
            externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "admin/accounts/#v1"),
            parameters = {
                    @Parameter(name = "local", description = "Only accounts on this server. " + ApiDocs.FLAG),
                    @Parameter(name = "remote", description = """
                            Only accounts on other servers. Asking for both `local` and `remote` lists both. \
                            """ + ApiDocs.FLAG),
                    @Parameter(name = "active", description = "Only accounts that aren't suspended, limited, or disabled. "
                            + ApiDocs.FLAG),
                    @Parameter(name = "pending", description = "Only sign-ups waiting for approval, which aren't accounts yet. "
                            + ApiDocs.FLAG),
                    @Parameter(name = "disabled", description = "Only accounts whose logins are disabled. " + ApiDocs.FLAG),
                    @Parameter(name = "sensitized", description = "Only accounts whose media an admin has marked sensitive. "
                            + ApiDocs.FLAG),
                    @Parameter(name = "silenced", description = "Only accounts that an admin has limited, or whose server is limited. "
                            + ApiDocs.FLAG),
                    @Parameter(name = "suspended", description = "Only suspended accounts. " + ApiDocs.FLAG),
                    @Parameter(name = "staff", description = "Only accounts whose role has permissions. " + ApiDocs.FLAG),
                    @Parameter(name = "role_ids[]", description = """
                            Only accounts on this server with one of these roles, one ID each. `user` is accounts \
                            without a role, and an unknown ID matches nothing. Leaves out sign-ups. Mastodon \
                            only has this in v2.""",
                            array = @ArraySchema(schema = @Schema(type = "string"))),
                    @Parameter(name = "username", description = "Only accounts whose username starts with this."),
                    @Parameter(name = "display_name", description = "Only accounts whose display name contains this."),
                    @Parameter(name = "by_domain", description = """
                            Only accounts whose actor URL is on this domain, which can differ from the one in `acct`."""),
                    @Parameter(name = "email", description = "Only the account with this email address."),
                    @Parameter(name = "limit", description = LIMIT_DESCRIPTION,
                            schema = @Schema(type = "integer", defaultValue = "" + PageLimits.ADMIN_ACCOUNTS)),
                    // The generic cursor descriptions say older and newer, which these IDs don't mean.
                    @Parameter(name = "max_id", description = "Only accounts with an ID lower than this."),
                    @Parameter(name = "since_id", description = "Only accounts with an ID higher than this."),
                    @Parameter(name = "min_id", description = """
                            Only accounts with an ID higher than this, starting with the closest to it.""")
            },
            responses = {
                    @ApiResponse(responseCode = "200", description = "The accounts.")
            })
    public ResponseEntity<List<AdminAccountResponse>> list(
            // The status flags are read by name, in Mastodon's order.
            @Parameter(hidden = true) @RequestParam Map<String, String> parameters,
            @RequestParam(name = "role_ids[]", required = false) List<String> roleIds,
            @RequestParam(required = false) String limit,
            @RequestParam(name = "max_id", required = false) String maxId,
            @RequestParam(name = "since_id", required = false) String sinceId,
            @RequestParam(name = "min_id", required = false) String minId) {
        var local = RequestParameters.flag(parameters.get("local"));
        var remote = RequestParameters.flag(parameters.get("remote"));
        var status = Status.ANY;
        String statusFlag = null;
        for (var entry : V1_STATUSES.entrySet()) {
            if (RequestParameters.flag(parameters.get(entry.getKey()))) {
                status = entry.getValue();
                statusFlag = entry.getKey();
            }
        }
        var staff = RequestParameters.flag(parameters.get("staff"));
        var filter = new AdminAccountFilter(
                local == remote ? null : local,
                status,
                staff,
                roleIds(roleIds),
                RequestParameters.filter(parameters.get("username")),
                RequestParameters.filter(parameters.get("display_name")),
                RequestParameters.filter(parameters.get("by_domain")),
                RequestParameters.filter(parameters.get("email")));
        var links = new LinkedHashMap<String, Object>();
        if (local) {
            links.put("local", "true");
        }
        if (remote) {
            links.put("remote", "true");
        }
        if (statusFlag != null) {
            links.put(statusFlag, "true");
        }
        if (staff) {
            links.put("staff", "true");
        }
        putFilters(links, filter);
        return list(filter, RequestParameters.adminAccountPage(limit, maxId, sinceId, minId), PATH, links);
    }

    @GetMapping(V2_PATH)
    @PreAuthorize("hasAuthority('SCOPE_admin:read:accounts') and hasAuthority('PERMISSION_MANAGE_USERS')")
    @Operation(
            operationId = "listAdminAccountsV2",
            summary = "List accounts",
            description = """
                    Differences from Mastodon: `status=pending` lists sign-ups waiting for approval, and other lists \
                    leave them out. `invited_by` and `ip` are ignored. Accounts are ordered by their \
                    IDs, which are random, rather than by age, from highest to lowest, and the cursors follow that \
                    order. Deleted accounts aren't listed.""",
            externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "admin/accounts/#v2"),
            parameters = {
                    @Parameter(name = "origin", description = "Only accounts on this server, or only those on others.",
                            schema = @Schema(allowableValues = {"local", "remote"})),
                    @Parameter(name = "status", description = """
                            Only accounts in this state. `active` is neither suspended, limited, nor disabled, and \
                            `silenced` is limited by an admin or by a limit on its server.""",
                            schema = @Schema(allowableValues = {"active", "pending", "disabled", "silenced", "suspended"})),
                    @Parameter(name = "permissions", description = "`staff` lists only accounts whose role has permissions.",
                            schema = @Schema(allowableValues = {"staff"})),
                    @Parameter(name = "role_ids[]", description = """
                            Only accounts on this server with one of these roles, one ID each. `user` is accounts \
                            without a role, and an unknown ID matches nothing. Leaves out sign-ups.""",
                            array = @ArraySchema(schema = @Schema(type = "string"))),
                    @Parameter(name = "username", description = "Only accounts whose username starts with this."),
                    @Parameter(name = "display_name", description = "Only accounts whose display name contains this."),
                    @Parameter(name = "by_domain", description = """
                            Only accounts whose actor URL is on this domain, which can differ from the one in `acct`."""),
                    @Parameter(name = "email", description = "Only the account with this email address."),
                    @Parameter(name = "limit", description = LIMIT_DESCRIPTION,
                            schema = @Schema(type = "integer", defaultValue = "" + PageLimits.ADMIN_ACCOUNTS)),
                    @Parameter(name = "max_id", description = "Only accounts with an ID lower than this."),
                    @Parameter(name = "since_id", description = "Only accounts with an ID higher than this."),
                    @Parameter(name = "min_id", description = """
                            Only accounts with an ID higher than this, starting with the closest to it.""")
            },
            responses = {
                    @ApiResponse(responseCode = "200", description = "The accounts."),
                    @ApiResponse(responseCode = "400", description = """
                            `origin`, `status`, or `permissions` has a value that isn't listed.""")
            })
    public ResponseEntity<List<AdminAccountResponse>> listV2(
            @RequestParam(required = false) String origin,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String permissions,
            @RequestParam(name = "role_ids[]", required = false) List<String> roleIds,
            @RequestParam(required = false) String username,
            @RequestParam(name = "display_name", required = false) String displayName,
            @RequestParam(name = "by_domain", required = false) String byDomain,
            @RequestParam(required = false) String email,
            @RequestParam(required = false) String limit,
            @RequestParam(name = "max_id", required = false) String maxId,
            @RequestParam(name = "since_id", required = false) String sinceId,
            @RequestParam(name = "min_id", required = false) String minId) {
        var filter = new AdminAccountFilter(
                switch (Optional.ofNullable(RequestParameters.filter(origin)).orElse("")) {
                    case "" -> null;
                    case "local" -> true;
                    case "remote" -> false;
                    default -> throw new UnknownFilterException("origin");
                },
                switch (Optional.ofNullable(RequestParameters.filter(status)).orElse("")) {
                    case "" -> Status.ANY;
                    case String value when V2_STATUSES.containsKey(value) -> V2_STATUSES.get(value);
                    default -> throw new UnknownFilterException("status");
                },
                switch (Optional.ofNullable(RequestParameters.filter(permissions)).orElse("")) {
                    case "" -> false;
                    case "staff" -> true;
                    default -> throw new UnknownFilterException("permissions");
                },
                roleIds(roleIds),
                RequestParameters.filter(username),
                RequestParameters.filter(displayName),
                RequestParameters.filter(byDomain),
                RequestParameters.filter(email));
        var links = new LinkedHashMap<String, Object>();
        if (filter.local() != null) {
            links.put("origin", filter.local() ? "local" : "remote");
        }
        if (filter.status() != Status.ANY) {
            links.put("status", filter.status().name().toLowerCase(Locale.ROOT));
        }
        if (filter.staffOnly()) {
            links.put("permissions", "staff");
        }
        putFilters(links, filter);
        return list(filter, RequestParameters.adminAccountPage(limit, maxId, sinceId, minId), V2_PATH, links);
    }

    @GetMapping(PATH + "/{id}")
    @PreAuthorize("hasAuthority('SCOPE_admin:read:accounts') and hasAuthority('PERMISSION_MANAGE_USERS')")
    @Operation(
            operationId = "getAdminAccount",
            summary = "View an account",
            description = "A sign-up waiting for approval is found by its ID too. A deleted account gets 404.",
            externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "admin/accounts/#get-one"),
            responses = {
                    @ApiResponse(responseCode = "200", description = "The account."),
                    @ApiResponse(responseCode = "404", description = ApiDocs.NOT_FOUND)
            })
    public AdminAccountResponse get(@Parameter(description = ApiDocs.ID) @PathVariable String id) {
        var account = RequestParameters.uuid(id).flatMap(this::findAccount);
        if (account.isPresent()) {
            return adminResponses.one(account.get());
        }
        return adminResponses.pending(findPending(id));
    }

    @PostMapping(path = PATH + "/{id}/action",
            consumes = {MediaType.APPLICATION_FORM_URLENCODED_VALUE, MediaType.MULTIPART_FORM_DATA_VALUE})
    @PreAuthorize("hasAuthority('SCOPE_admin:write:accounts') and hasAuthority('PERMISSION_MANAGE_USERS')")
    public Map<String, Object> actionFromForm(
            @AuthenticationPrincipal TokenPrincipal token,
            @Parameter(description = ApiDocs.ID) @PathVariable String id,
            @RequestParam MultiValueMap<String, String> form) {
        return action(token, id, form.toSingleValueMap());
    }

    @PostMapping(path = PATH + "/{id}/action", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAuthority('SCOPE_admin:write:accounts') and hasAuthority('PERMISSION_MANAGE_USERS')")
    // The API docs combine both mappings into one operation, and this replaces what the other one documents.
    @Operation(
            operationId = "actOnAccount",
            summary = "Warn, suspend, limit, disable, or mark sensitive an account",
            description = """
                    `silence` limits the account: it's hidden from people who don't follow it, and its follows wait \
                    for approval. `disable` stops the account logging in, ends its sessions, and refuses its tokens \
                    until it's enabled, but leaves it public. Only local accounts can be disabled. `sensitive` marks \
                    the media in the account's new and edited statuses as sensitive, on this server and, for a local \
                    account, on others. Statuses it already has stay as they are. `none` only warns the account.

                    A local account gets a warning with `text`, as a `moderation_warning` notification and by email, \
                    unless `send_email_notification` is false. It can see the warning on the website either way, and \
                    appeal it for 20 days.

                    Differences from Mastodon: `report_id` resolves only that report, whatever the `type`, and other \
                    reports about the account stay open. It needs a role that can handle reports. `text` can have \
                    2000 characters. There are no warning presets, so `warning_preset_id` gets 422. Accounts on \
                    other servers aren't warned, and `none` gets 403 for them. \
                    Warning, suspending, or disabling yourself, suspending or disabling the server's last admin, or an account whose role doesn't \
                    rank below yours, gets 403, with the reason in `error`. Only admins can act on admins.""",
            externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "admin/accounts/#action"),
            responses = {
                    @ApiResponse(responseCode = "200", description = "An empty object."),
                    @ApiResponse(responseCode = "403", description = """
                            The token has none of the scopes listed, or the user's role doesn't have the permission, \
                            or the account is the user's own, or ranks too high for them, or is the last admin's, or \
                            one on another server is being disabled or only warned."""),
                    @ApiResponse(responseCode = "404", description = "The account or the report wasn't found, or the account is deleted."),
                    @ApiResponse(responseCode = "413", description = "The body is too large."),
                    @ApiResponse(responseCode = "422", description = """
                            `type` isn't one of these, `text` is too long, the report is about another account, or \
                            `warning_preset_id` is given.""")
            })
    @RequestBody(required = true, content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = AccountActionBody.class)))
    public Map<String, Object> actionFromJson(
            @AuthenticationPrincipal TokenPrincipal token,
            @Parameter(description = ApiDocs.ID) @PathVariable String id,
            HttpServletRequest request)
            throws IOException {
        return action(token, id, json.read(request, MAX_BODY_BYTES));
    }

    @PostMapping(PATH + "/{id}/enable")
    @PreAuthorize("hasAuthority('SCOPE_admin:write:accounts') and hasAuthority('PERMISSION_MANAGE_USERS')")
    @Operation(
            operationId = "enableAccount",
            summary = "Allow an account to log in again",
            description = "Its tokens from before it was disabled work again.",
            externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "admin/accounts/#enable"),
            responses = {
                    @ApiResponse(responseCode = "200", description = "The account."),
                    @ApiResponse(responseCode = "403", description = """
                            The token has none of the scopes listed, or the user's role doesn't have the permission, \
                            or the account is on another server, or ranks too high for them."""),
                    @ApiResponse(responseCode = "404", description = "Not found, or the account is deleted.")
            })
    public AdminAccountResponse enable(
            @AuthenticationPrincipal TokenPrincipal token,
            @Parameter(description = ApiDocs.ID) @PathVariable String id) {
        var account = find(id);
        accounts.setDisabled(account.id(), false, token.actorId());
        return adminResponses.one(find(id));
    }

    @PostMapping(PATH + "/{id}/approve")
    @PreAuthorize("hasAuthority('SCOPE_admin:write:accounts') and hasAuthority('PERMISSION_MANAGE_USERS')")
    @Operation(
            operationId = "approveAccount",
            summary = "Approve a sign-up",
            description = """
                    Makes the account, with the sign-up's ID, and emails them that it's ready.

                    Differences from Mastodon: a sign-up that another admin approved or rejected first gets 403, \
                    with the reason in `error`.""",
            externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "admin/accounts/#approve"),
            responses = {
                    @ApiResponse(responseCode = "200", description = "The new account."),
                    @ApiResponse(responseCode = "403", description = """
                            The token has none of the scopes listed, or the user's role doesn't have the permission, \
                            or someone else answered the sign-up first."""),
                    @ApiResponse(responseCode = "404", description = "No sign-up with this ID is waiting for approval.")
            })
    public AdminAccountResponse approve(@Parameter(description = ApiDocs.ID) @PathVariable String id) {
        var signUp = findPending(id);
        if (!accounts.approve(signUp.id())) {
            throw new AccountActionRefusedException(ANSWERED);
        }
        return adminResponses.one(find(id));
    }

    @PostMapping(PATH + "/{id}/reject")
    @PreAuthorize("hasAuthority('SCOPE_admin:write:accounts') and hasAuthority('PERMISSION_MANAGE_USERS')")
    @Operation(
            operationId = "rejectAccount",
            summary = "Reject a sign-up",
            description = """
                    Removes the sign-up, and emails them that it wasn't approved.

                    Differences from Mastodon: a sign-up that another admin approved or rejected first gets 403, \
                    with the reason in `error`.""",
            externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "admin/accounts/#reject"),
            responses = {
                    @ApiResponse(responseCode = "200", description = "The sign-up, as it was rejected."),
                    @ApiResponse(responseCode = "403", description = """
                            The token has none of the scopes listed, or the user's role doesn't have the permission, \
                            or someone else answered the sign-up first."""),
                    @ApiResponse(responseCode = "404", description = "No sign-up with this ID is waiting for approval.")
            })
    public AdminAccountResponse reject(@Parameter(description = ApiDocs.ID) @PathVariable String id) {
        var signUp = findPending(id);
        if (!accounts.reject(signUp.id())) {
            throw new AccountActionRefusedException(ANSWERED);
        }
        return adminResponses.pending(signUp);
    }

    @PostMapping(PATH + "/{id}/unsuspend")
    @PreAuthorize("hasAuthority('SCOPE_admin:write:accounts') and hasAuthority('PERMISSION_MANAGE_USERS')")
    @Operation(
            operationId = "unsuspendAccount",
            summary = "End an account's suspension",
            externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "admin/accounts/#unsuspend"),
            responses = {
                    @ApiResponse(responseCode = "200", description = "The account."),
                    @ApiResponse(responseCode = "403", description = """
                            The token has none of the scopes listed, or the user's role doesn't have the permission, \
                            or the account ranks too high for them. Also when the account isn't suspended."""),
                    @ApiResponse(responseCode = "404", description = "Not found, or the account is deleted.")
            })
    public AdminAccountResponse unsuspend(
            @AuthenticationPrincipal TokenPrincipal token,
            @Parameter(description = ApiDocs.ID) @PathVariable String id) {
        var account = find(id);
        accounts.unsuspend(account.id(), token.actorId());
        return adminResponses.one(find(id));
    }

    @PostMapping(PATH + "/{id}/unsilence")
    @PreAuthorize("hasAuthority('SCOPE_admin:write:accounts') and hasAuthority('PERMISSION_MANAGE_USERS')")
    @Operation(
            operationId = "unsilenceAccount",
            summary = "End an account's limit",
            description = """
                    Only ends an admin's limit on the account itself. A limit on its server still applies, so \
                    `silenced` can stay true.""",
            externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "admin/accounts/#unsilence"),
            responses = {
                    @ApiResponse(responseCode = "200", description = "The account."),
                    @ApiResponse(responseCode = "403", description = """
                            The token has none of the scopes listed, or the user's role doesn't have the permission, \
                            or the account ranks too high for them."""),
                    @ApiResponse(responseCode = "404", description = "Not found, or the account is deleted.")
            })
    public AdminAccountResponse unsilence(
            @AuthenticationPrincipal TokenPrincipal token,
            @Parameter(description = ApiDocs.ID) @PathVariable String id) {
        var account = find(id);
        accounts.setLimited(account.id(), false, token.actorId());
        return adminResponses.one(find(id));
    }

    @PostMapping(PATH + "/{id}/unsensitive")
    @PreAuthorize("hasAuthority('SCOPE_admin:write:accounts') and hasAuthority('PERMISSION_MANAGE_USERS')")
    @Operation(
            operationId = "unsensitiveAccount",
            summary = "Stop marking an account's media as sensitive",
            description = """
                    Statuses already marked stay marked. An account that marks its own media as sensitive keeps \
                    doing so.""",
            externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "admin/accounts/#unsensitive"),
            responses = {
                    @ApiResponse(responseCode = "200", description = "The account."),
                    @ApiResponse(responseCode = "403", description = """
                            The token has none of the scopes listed, or the user's role doesn't have the permission, \
                            or the account ranks too high for them."""),
                    @ApiResponse(responseCode = "404", description = "Not found, or the account is deleted.")
            })
    public AdminAccountResponse unsensitive(
            @AuthenticationPrincipal TokenPrincipal token,
            @Parameter(description = ApiDocs.ID) @PathVariable String id) {
        var account = find(id);
        accounts.setSensitized(account.id(), false, token.actorId());
        return adminResponses.one(find(id));
    }

    @DeleteMapping(PATH + "/{id}")
    @PreAuthorize("hasAuthority('SCOPE_admin:write:accounts') and hasAuthority('PERMISSION_MANAGE_USERS') "
            + "and hasAuthority('PERMISSION_DELETE_USER_DATA')")
    @Operation(
            operationId = "deleteAccount",
            summary = "Delete an account",
            description = """
                    Differences from Mastodon: the account doesn't have to be suspended first. Only accounts on this \
                    server can be deleted, and one on another server gets 403. Deleting yourself, or the server's \
                    last admin, gets 403, with the reason in `error`. The permission to delete accounts isn't enough \
                    without the one to manage them.""",
            externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "admin/accounts/#delete"),
            responses = {
                    @ApiResponse(responseCode = "200", description = "The account, as it was deleted."),
                    @ApiResponse(responseCode = "403", description = """
                            The token has none of the scopes listed, or the user's role doesn't have the permission, \
                            or the account is on another server, or is the \
                            user's own, or ranks too high for them, or is the last admin's."""),
                    @ApiResponse(responseCode = "404", description = "Not found, or the account is already deleted.")
            })
    public AdminAccountResponse delete(
            @AuthenticationPrincipal TokenPrincipal token,
            @Parameter(description = ApiDocs.ID) @PathVariable String id) {
        var account = find(id);
        accounts.delete(account.id(), token.actorId());
        return adminResponses.one(actors.findById(account.id()).orElse(account));
    }

    @ExceptionHandler
    ResponseEntity<Map<String, String>> refused(AccountActionRefusedException e) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("error", e.getMessage()));
    }

    @ExceptionHandler
    ResponseEntity<Map<String, String>> invalidWarning(InvalidWarningException e) {
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_CONTENT)
                .body(Map.of("error", "Validation failed: " + e.getMessage()));
    }

    /**
     * Mastodon's answer to a filter value it doesn't know.
     */
    @ExceptionHandler
    ResponseEntity<Map<String, String>> unknownFilter(UnknownFilterException e) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of("error", e.getMessage()));
    }

    private ResponseEntity<List<AdminAccountResponse>> list(
            AdminAccountFilter filter, IdPage page, String path, Map<String, Object> links) {
        List<UUID> ids;
        List<AdminAccountResponse> body;
        if (filter.status() == Status.PENDING) {
            var found = search.pending(filter, page);
            ids = found.stream().map(PendingAccount::id).toList();
            body = found.stream().map(adminResponses::pending).toList();
        } else {
            ids = search.accounts(filter, page);
            var byId = actors.findByIds(ids).stream()
                    .filter(actor -> !actor.isDeleted())
                    .collect(Collectors.toMap(Actor::id, actor -> actor));
            // An account deleted since the IDs were read is left out.
            body = adminResponses.list(ids.stream().filter(byId::containsKey).map(byId::get).toList());
        }
        var response = ResponseEntity.ok();
        PageLinks.addTo(response, instance, path, links, page.limit(), ids);
        return response.body(body);
    }

    private static Set<String> roleIds(@Nullable List<String> values) {
        return values == null ? Set.of() : values.stream()
                .filter(value -> !value.isBlank())
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private static void putFilters(Map<String, Object> links, AdminAccountFilter filter) {
        if (!filter.roleIds().isEmpty()) {
            links.put("role_ids[]", filter.roleIds());
        }
        if (filter.usernamePrefix() != null) {
            links.put("username", filter.usernamePrefix());
        }
        if (filter.displayName() != null) {
            links.put("display_name", filter.displayName());
        }
        if (filter.domain() != null) {
            links.put("by_domain", filter.domain());
        }
        if (filter.email() != null) {
            links.put("email", filter.email());
        }
    }

    private static Map<String, Status> statuses(String... names) {
        var statuses = new LinkedHashMap<String, Status>();
        for (var name : names) {
            statuses.put(name, Status.valueOf(name.toUpperCase(Locale.ROOT)));
        }
        return statuses;
    }

    private Map<String, Object> action(TokenPrincipal token, String id, Map<String, ?> parameters) {
        var account = find(id);
        var type = RequestParameters.string(parameters, "type");
        var action = Optional.ofNullable(type).flatMap(WarningAction::fromValue)
                .filter(found -> found != WarningAction.DELETE_STATUSES)
                .orElseThrow(() -> new InvalidRequestException(
                        "Validation failed: type has to be none, sensitive, disable, silence, or suspend"));
        // Leaving out what the preset says would tell the account less than an admin meant to.
        if (isGiven(parameters, "warning_preset_id")) {
            throw new InvalidRequestException("Validation failed: this server has no warning presets");
        }
        var notify = !isGiven(parameters, "send_email_notification")
                || RequestParameters.flag(parameters, "send_email_notification");
        accounts.act(account.id(), new StaffAction(action, RequestParameters.string(parameters, "text"),
                report(token, RequestParameters.string(parameters, "report_id")), notify), token.actorId());
        return Map.of();
    }

    /**
     * Whether a parameter has a value. Forms send the fields nobody filled in as empty.
     */
    private static boolean isGiven(Map<String, ?> parameters, String name) {
        return switch (parameters.get(name)) {
            case null -> false;
            case String string -> !string.isEmpty();
            default -> true;
        };
    }

    private @Nullable UUID report(TokenPrincipal token, @Nullable String id) {
        if (id == null) {
            return null;
        }
        // Acting on an account resolves the report, which acting on accounts alone doesn't allow.
        if (!token.permissions().contains(Permission.MANAGE_REPORTS)) {
            throw new AccountActionRefusedException("Your role can't handle reports, so leave out report_id.");
        }
        return RequestParameters.uuid(id).flatMap(reports::find).map(Report::id)
                .orElseThrow(RecordNotFoundException::new);
    }

    private Actor find(String id) {
        return RequestParameters.uuid(id).flatMap(this::findAccount).orElseThrow(RecordNotFoundException::new);
    }

    /**
     * A deleted account can't be managed any more, so it's treated as gone.
     */
    private Optional<Actor> findAccount(UUID id) {
        return actors.findById(id).filter(account -> !account.isDeleted());
    }

    private PendingAccount findPending(String id) {
        return RequestParameters.uuid(id).flatMap(search::pending).orElseThrow(RecordNotFoundException::new);
    }

    /**
     * Only documents the body, which is read by hand.
     */
    @Schema(name = "AccountAction")
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    private record AccountActionBody(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"none", "sensitive", "disable", "silence", "suspend"})
            String type,
            @Schema(description = "What to tell the account, as plain text.", maxLength = Warnings.MAX_TEXT_LENGTH)
            @Nullable String text,
            @Schema(description = "A report about the account, which this resolves. The warning lists its statuses.")
            @Nullable String reportId,
            @Schema(description = "Whether to tell the account, in the app and by email.", defaultValue = "true")
            @Nullable Boolean sendEmailNotification) {
    }

    /**
     * A filter's value that Mastodon would refuse as unknown.
     */
    static final class UnknownFilterException extends RuntimeException {

        UnknownFilterException(String name) {
            super("Unknown " + name + " filter");
        }
    }
}
