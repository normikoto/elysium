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
import org.springframework.http.CacheControl;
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
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static dev.biribiri.elysium.api.web.RequestParameters.string;

/**
 * Pleroma's two-factor login settings. Two of the {@code GET} endpoints change the account, as on Pleroma, so they need a
 * write scope. No answer may be cached, since they hold secrets or would hide a change.
 */
@RestController
@Tag(name = "Accounts")
public class PleromaTwoFactorController {
    private static final int MAX_BODY_BYTES = 4 * 1024;
    private static final String DOCS = "https://docs.akkoma.dev/stable/development/API/pleroma_api/";
    private static final String NO_USER = "The token has no user.";
    private static final String LARGE = "The JSON body exceeds 4 KiB.";
    private static final String LIMIT = "Too many attempts. Retry-After gives the wait in seconds.";
    private static final String BUSY = "The server is busy.";

    private final AccountSettings settings;
    private final JsonBodies json;

    PleromaTwoFactorController(AccountSettings settings, JsonBodies json) {
        this.settings = settings;
        this.json = json;
    }

    @GetMapping("/api/pleroma/accounts/mfa")
    @PreAuthorize("hasAuthority('SCOPE_read:accounts')")
    @Operation(operationId = "getTwoFactorSettings", summary = "See whether two-factor login is on",
            description = "`enabled` and `totp` are always the same. " + ApiDocs.NEEDS_USER,
            externalDocs = @ExternalDocumentation(url = DOCS),
            responses = @ApiResponse(responseCode = "422", description = NO_USER))
    public ResponseEntity<TwoFactorSettingsResponse> twoFactorSettings(@AuthenticationPrincipal TokenPrincipal token) {
        var on = settings.isTwoFactorOn(user(token));
        return answer(new TwoFactorSettingsResponse(new Methods(on, on)));
    }

    @GetMapping("/api/pleroma/accounts/mfa/backup_codes")
    @PreAuthorize("hasAuthority('SCOPE_write:accounts')")
    @Operation(operationId = "createRecoveryCodes", summary = "Replace your recovery codes",
            description = "Each call returns 10 new codes and stops the old ones from working, even when two-factor login is on. "
                    + "Call this before turning it on. " + ApiDocs.NEEDS_USER,
            externalDocs = @ExternalDocumentation(url = DOCS),
            responses = @ApiResponse(responseCode = "422", description = NO_USER))
    public ResponseEntity<RecoveryCodesResponse> recoveryCodes(@AuthenticationPrincipal TokenPrincipal token) {
        return answer(new RecoveryCodesResponse(settings.createRecoveryCodes(user(token))));
    }

    @GetMapping("/api/pleroma/accounts/mfa/setup/totp")
    @PreAuthorize("hasAuthority('SCOPE_write:accounts')")
    @Operation(operationId = "setUpTwoFactor", summary = "Start setting up two-factor login",
            description = "Each call replaces the secret of an unfinished setup. Nothing else changes until it's confirmed. "
                    + ApiDocs.NEEDS_USER,
            externalDocs = @ExternalDocumentation(url = DOCS),
            responses = @ApiResponse(responseCode = "422",
                    description = "Two-factor login is already on or the token has no user."))
    public ResponseEntity<TwoFactorSetupResponse> setUp(@AuthenticationPrincipal TokenPrincipal token) {
        var setup = settings.startTwoFactorSetup(user(token));
        return answer(new TwoFactorSetupResponse(setup.key(), setup.provisioningUri()));
    }

    @PostMapping("/api/pleroma/accounts/mfa/confirm/totp")
    @PreAuthorize("hasAuthority('SCOPE_write:accounts')")
    @Operation(operationId = "confirmTwoFactor", summary = "Turn on two-factor login",
            description = "Signs out all browsers. Apps keep their access. Needs recovery codes and a setup first, the current "
                    + "password, and a code from the authenticator app. Wrong passwords and codes count toward login limits. "
                    + ApiDocs.NEEDS_USER,
            externalDocs = @ExternalDocumentation(url = DOCS),
            responses = {
                    @ApiResponse(responseCode = "200", description = "Two-factor login is on. Returns an empty object."),
                    @ApiResponse(responseCode = "413", description = LARGE),
                    @ApiResponse(responseCode = "422", description = "The password or code is wrong, there are no recovery codes, "
                            + "no setup was started, the token has no user, or the request body is malformed."),
                    @ApiResponse(responseCode = "429", description = LIMIT),
                    @ApiResponse(responseCode = "503", description = BUSY)
            })
    @RequestBody(content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
            schema = @Schema(implementation = ConfirmTwoFactorBody.class)))
    public ResponseEntity<Map<String, String>> confirm(
            @AuthenticationPrincipal TokenPrincipal token, HttpServletRequest request) throws IOException {
        var id = user(token);
        var body = json.readAny(request, MAX_BODY_BYTES);
        settings.confirmTwoFactor(id, request, string(body, "password"), string(body, "code"));
        return answer(Map.of());
    }

    @DeleteMapping("/api/pleroma/accounts/mfa/totp")
    @PreAuthorize("hasAuthority('SCOPE_write:accounts')")
    @Operation(operationId = "disableTwoFactor", summary = "Turn off two-factor login",
            description = "Also removes the recovery codes and any unfinished setup. Requires the current password. Incorrect "
                    + "passwords count toward login limits. A wrong password returns HTTP 200 with `error`. "
                    + ApiDocs.NEEDS_USER,
            externalDocs = @ExternalDocumentation(url = DOCS),
            responses = {
                    @ApiResponse(responseCode = "200", description = "Either an empty object or an error in `error`."),
                    @ApiResponse(responseCode = "413", description = LARGE),
                    @ApiResponse(responseCode = "422", description = "The token has no user or the request body is malformed."),
                    @ApiResponse(responseCode = "429", description = LIMIT),
                    @ApiResponse(responseCode = "503", description = BUSY)
            })
    @RequestBody(content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
            schema = @Schema(implementation = DisableTwoFactorBody.class)))
    public ResponseEntity<Map<String, String>> disable(
            @AuthenticationPrincipal TokenPrincipal token, HttpServletRequest request) throws IOException {
        var id = user(token);
        var body = json.readAny(request, MAX_BODY_BYTES);
        settings.disableTwoFactor(id, request, string(body, "password"));
        return answer(Map.of());
    }

    private static UUID user(TokenPrincipal token) {
        return token.actorId().orElseThrow(InvalidRequestException::requiresUser);
    }

    private static <T> ResponseEntity<T> answer(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }

    @ExceptionHandler
    ResponseEntity<Map<String, String>> refused(AccountSettings.Refused e, HttpServletRequest request) {
        var status = e.status();
        // pleroma-fe only reads the error from a successful answer when turning this off, and gets stuck otherwise. When
        // turning it on, it takes any successful answer to mean that it's on.
        if (status == HttpStatus.UNPROCESSABLE_CONTENT && request.getMethod().equals("DELETE")) {
            status = HttpStatus.OK;
        }
        var response = ResponseEntity.status(status).cacheControl(CacheControl.noStore());
        var retryAfter = e.retryAfter();
        if (retryAfter != null) {
            response.header(HttpHeaders.RETRY_AFTER, retryAfter);
        }
        return response.body(Map.of("error", e.getMessage()));
    }

    /**
     * Whether two-factor login is on, and with which methods.
     */
    public record TwoFactorSettingsResponse(Methods settings) {
    }

    /**
     * Two-factor login's state, and that of its only method.
     */
    public record Methods(boolean enabled, boolean totp) {
    }

    /**
     * New recovery codes, which can't be read again.
     */
    public record RecoveryCodesResponse(List<String> codes) {
    }

    /**
     * What an authenticator app needs, to type in or to scan.
     */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record TwoFactorSetupResponse(String key, String provisioningUri) {
    }

    private record ConfirmTwoFactorBody(String password, String code) {
    }

    private record DisableTwoFactorBody(String password) {
    }
}
