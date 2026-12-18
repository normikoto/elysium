package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.auth.PasswordResetLimitException;
import dev.biribiri.elysium.auth.PasswordResetRequests;
import io.swagger.v3.oas.annotations.ExternalDocumentation;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Pleroma's {@code POST /auth/password}, which pleroma-fe's "forgot password" page calls. It's allowed from any origin,
 * since a frontend can be served from somewhere else, and it needs no credentials.
 */
@CrossOrigin
@RestController
@Tag(name = "Passwords", description = "Resetting a forgotten password by email.")
class PasswordResetRequestController {

    private final PasswordResetRequests resets;

    PasswordResetRequestController(PasswordResetRequests resets) {
        this.resets = resets;
    }

    @PostMapping("/auth/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(
            operationId = "requestPasswordReset",
            summary = "Email a link to reset a password",
            description = """
                    Emails a link to choose a new password, which stops working after an hour, to the account with \
                    this confirmed address. The answer is the same whether or not an account has the address, \
                    whether the address is valid, and whether the server can send email. Nothing is sent to an \
                    account that's suspended or can't log in. An address can be asked for 5 times an hour, and an \
                    account is sent at most 3 links an hour.

                    Differences from Pleroma: `nickname` isn't accepted, and NodeInfo's `metadata.mailerEnabled` says \
                    whether the server can send email.""",
            externalDocs = @ExternalDocumentation(
                    url = "https://docs.akkoma.dev/stable/development/API/pleroma_api/#post-authpassword"),
            responses = {
                    @ApiResponse(responseCode = "204", description = "The request was taken."),
                    @ApiResponse(responseCode = "429", description = "Too many requests came from this address.",
                            headers = @Header(name = "Retry-After", description = "Seconds before retrying.",
                                    schema = @Schema(type = "integer")))
            })
    void request(
            @Parameter(description = "The account's email address, in the query or a form body.")
            @RequestParam(required = false) @Nullable String email,
            HttpServletRequest request) {
        resets.request(request, email);
    }

    @ExceptionHandler
    ResponseEntity<Map<String, String>> tooMany(PasswordResetLimitException e) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header(HttpHeaders.RETRY_AFTER, e.retryAfterSeconds())
                .body(Map.of("error", e.getMessage()));
    }
}
