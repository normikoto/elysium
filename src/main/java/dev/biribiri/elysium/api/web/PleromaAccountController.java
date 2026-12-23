package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.auth.AccountSettings;
import dev.biribiri.elysium.auth.TokenPrincipal;
import io.swagger.v3.oas.annotations.ExternalDocumentation;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.parameters.RequestBody;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static dev.biribiri.elysium.api.web.RequestParameters.string;

/**
 * Pleroma's account settings. Its frontend reads password errors only on a successful response, but treats
 * any successful alias edit as accepted.
 */
@RestController
@Tag(name = "Accounts")
public class PleromaAccountController {
    private static final int MAX_BODY_BYTES = 4 * 1024;
    private static final String DOCS = "https://docs.akkoma.dev/stable/development/API/pleroma_api/";
    private static final String CHECK = """
            Requires the current password. Incorrect passwords count toward login limits. A wrong password or invalid change returns \
            HTTP 200 with `error`.\s""" + ApiDocs.NEEDS_USER;
    private static final String SUCCESS = "Either {\"status\":\"success\"} or an error in `error`.";
    private static final String LIMIT = "Too many attempts. Retry-After gives the wait in seconds for login limits.";
    private static final String INVALID = "The token has no user or the request body is malformed.";
    private static final String LARGE = "The JSON body exceeds 4 KiB.";
    private static final Map<String, String> DONE = Map.of("status", "success");

    private final AccountSettings settings;
    private final JsonBodies json;

    PleromaAccountController(AccountSettings settings, JsonBodies json) {
        this.settings = settings;
        this.json = json;
    }

    @PostMapping("/api/pleroma/change_password")
    @PreAuthorize("hasAuthority('SCOPE_write:accounts')")
    @Operation(operationId = "changePassword", summary = "Change your password",
            description = "Signs out all browsers and revokes all app access, including this token. Use 8 to 128 characters. "
                    + CHECK,
            externalDocs = @ExternalDocumentation(url = DOCS),
            responses = {
                    @ApiResponse(responseCode = "200", description = SUCCESS),
                    @ApiResponse(responseCode = "413", description = LARGE),
                    @ApiResponse(responseCode = "422", description = INVALID),
                    @ApiResponse(responseCode = "429", description = LIMIT),
                    @ApiResponse(responseCode = "503", description = "The server is busy.")
            })
    @RequestBody(content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
            schema = @Schema(implementation = ChangePasswordBody.class)))
    public Map<String, String> changePassword(@AuthenticationPrincipal TokenPrincipal token, HttpServletRequest request)
            throws IOException {
        var id = user(token);
        var body = json.readAny(request, MAX_BODY_BYTES);
        settings.changePassword(id, request, string(body, "password"),
                string(body, "new_password"), string(body, "new_password_confirmation"));
        return DONE;
    }

    @PostMapping("/api/pleroma/change_email")
    @PreAuthorize("hasAuthority('SCOPE_write:accounts')")
    @Operation(operationId = "changeEmail", summary = "Request a new email address",
            description = "Requires SMTP. Confirm the new address within a day. The old address works until then. "
                    + "At most five requests per account per hour. Confirmation invalidates old password reset links. "
                    + "An address or provider that an admin has blocked is refused. "
                    + CHECK,
            externalDocs = @ExternalDocumentation(url = DOCS + "#apipleromachange_email"),
            responses = {
                    @ApiResponse(responseCode = "200", description = SUCCESS),
                    @ApiResponse(responseCode = "413", description = LARGE),
                    @ApiResponse(responseCode = "422", description = INVALID),
                    @ApiResponse(responseCode = "429", description = LIMIT),
                    @ApiResponse(responseCode = "503", description = "The server is busy, cannot send mail, or cannot look up "
                            + "the address's mail servers.")
            })
    @RequestBody(content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
            schema = @Schema(implementation = ChangeEmailBody.class)))
    public Map<String, String> changeEmail(@AuthenticationPrincipal TokenPrincipal token, HttpServletRequest request)
            throws IOException {
        var id = user(token);
        var body = json.readAny(request, MAX_BODY_BYTES);
        settings.changeEmail(id, request, string(body, "password"), string(body, "email"));
        return DONE;
    }

    @PostMapping("/api/pleroma/delete_account")
    @PreAuthorize("hasAuthority('SCOPE_write:accounts')")
    @Operation(operationId = "deleteOwnAccount", summary = "Permanently delete your account",
            description = "The last admin can't delete their account. "
                    + CHECK,
            externalDocs = @ExternalDocumentation(url = DOCS + "#apipleromadelete_account"),
            responses = {
                    @ApiResponse(responseCode = "200", description = SUCCESS),
                    @ApiResponse(responseCode = "413", description = LARGE),
                    @ApiResponse(responseCode = "422", description = INVALID),
                    @ApiResponse(responseCode = "429", description = LIMIT),
                    @ApiResponse(responseCode = "503", description = "The server is busy.")
            })
    @RequestBody(content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
            schema = @Schema(implementation = DeleteAccountBody.class)))
    public Map<String, String> deleteOwnAccount(@AuthenticationPrincipal TokenPrincipal token, HttpServletRequest request)
            throws IOException {
        var id = user(token);
        var body = json.readAny(request, MAX_BODY_BYTES);
        settings.delete(id, request, string(body, "password"));
        return DONE;
    }

    @PostMapping("/api/pleroma/move_account")
    @PreAuthorize("hasAuthority('SCOPE_write:accounts')")
    @Operation(operationId = "moveOwnAccount", summary = "Move your followers",
            description = "Moving followers is irreversible. The target must list you as an alias. "
                    + "Use a local username or user@server. Moves are 30 days apart. "
                    + CHECK,
            externalDocs = @ExternalDocumentation(url = DOCS + "#apipleromamove_account"),
            responses = {
                    @ApiResponse(responseCode = "200", description = SUCCESS),
                    @ApiResponse(responseCode = "413", description = LARGE),
                    @ApiResponse(responseCode = "422", description = INVALID),
                    @ApiResponse(responseCode = "429", description = "Too many attempts or account lookups."),
                    @ApiResponse(responseCode = "503", description = "The server is busy.")
            })
    @RequestBody(content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
            schema = @Schema(implementation = MoveAccountBody.class)))
    public Map<String, String> moveOwnAccount(@AuthenticationPrincipal TokenPrincipal token, HttpServletRequest request)
            throws IOException {
        var id = user(token);
        var body = json.readAny(request, MAX_BODY_BYTES);
        settings.move(id, request, string(body, "password"), string(body, "target_account"));
        return DONE;
    }

    @GetMapping("/api/pleroma/aliases")
    @PreAuthorize("hasAuthority('SCOPE_read:accounts')")
    @Operation(operationId = "listAccountAliases", summary = "List your account aliases",
            description = "Returns addresses, or actor URIs for unavailable accounts. "
                    + ApiDocs.NEEDS_USER,
            externalDocs = @ExternalDocumentation(url = DOCS + "#apipleromaaliases"),
            responses = {
                    @ApiResponse(responseCode = "422", description = "The token has no user.")
            })
    public Map<String, List<String>> aliases(@AuthenticationPrincipal TokenPrincipal token) {
        return Map.of("aliases", settings.aliases(user(token)));
    }

    @PutMapping("/api/pleroma/aliases")
    @PreAuthorize("hasAuthority('SCOPE_write:accounts')")
    @Operation(operationId = "addAlias", summary = "Add an account alias",
            description = "Use a local username or user@server. Up to ten accounts can move here. "
                    + ApiDocs.NEEDS_USER,
            externalDocs = @ExternalDocumentation(url = DOCS + "#apipleromaaliases"),
            responses = {
                    @ApiResponse(responseCode = "200", description = "Returns {\"status\":\"success\"}."),
                    @ApiResponse(responseCode = "413", description = LARGE),
                    @ApiResponse(responseCode = "422", description = "The alias is invalid or the token has no user."),
                    @ApiResponse(responseCode = "429", description = "Too many attempts or account lookups.")
            })
    @RequestBody(content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
            schema = @Schema(implementation = AccountAliasBody.class)))
    public Map<String, String> addAlias(@AuthenticationPrincipal TokenPrincipal token, HttpServletRequest request)
            throws IOException {
        var id = user(token);
        var body = json.readAny(request, MAX_BODY_BYTES);
        settings.addAlias(id, string(body, "alias"));
        return DONE;
    }

    @DeleteMapping("/api/pleroma/aliases")
    @PreAuthorize("hasAuthority('SCOPE_write:accounts')")
    @Operation(operationId = "removeAlias", summary = "Remove an account alias",
            description = "Use a local username or the address or URI returned by GET /api/pleroma/aliases. "
                    + ApiDocs.NEEDS_USER,
            externalDocs = @ExternalDocumentation(url = DOCS + "#apipleromaaliases"),
            responses = {
                    @ApiResponse(responseCode = "200", description = "Returns {\"status\":\"success\"}."),
                    @ApiResponse(responseCode = "413", description = LARGE),
                    @ApiResponse(responseCode = "422", description = "The alias is invalid or the token has no user.")
            })
    @RequestBody(content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
            schema = @Schema(implementation = AccountAliasBody.class)))
    public Map<String, String> removeAlias(@AuthenticationPrincipal TokenPrincipal token, HttpServletRequest request)
            throws IOException {
        var id = user(token);
        var body = json.readAny(request, MAX_BODY_BYTES);
        settings.removeAlias(id, string(body, "alias"));
        return DONE;
    }

    private static UUID user(TokenPrincipal token) {
        return token.actorId().orElseThrow(InvalidRequestException::requiresUser);
    }

    @ExceptionHandler
    ResponseEntity<Map<String, String>> refused(AccountSettings.Refused e, HttpServletRequest request) {
        var status = e.status();
        if (status == HttpStatus.UNPROCESSABLE_CONTENT && request.getMethod().equals("POST")) {
            status = HttpStatus.OK;
        }
        var response = ResponseEntity.status(status);
        var retryAfter = e.retryAfter();
        if (retryAfter != null) {
            response.header(HttpHeaders.RETRY_AFTER, retryAfter);
        }
        return response.body(Map.of("error", e.getMessage()));
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    private record ChangePasswordBody(String password, String newPassword, String newPasswordConfirmation) {
    }

    private record ChangeEmailBody(String password, String email) {
    }

    private record DeleteAccountBody(String password) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    private record MoveAccountBody(String password, String targetAccount) {
    }

    private record AccountAliasBody(String alias) {
    }
}
