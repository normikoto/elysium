package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.auth.AppSignUps;
import dev.biribiri.elysium.auth.ConfirmationRefusedException;
import dev.biribiri.elysium.auth.InvalidAccessTokenException;
import dev.biribiri.elysium.auth.InvalidSignUpException;
import dev.biribiri.elysium.auth.SignUpLimitException;
import dev.biribiri.elysium.auth.SignUpUnavailableException;
import io.swagger.v3.oas.annotations.ExternalDocumentation;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.parameters.RequestBody;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.Map;

/**
 * Mastodon's {@code POST /api/v1/emails/confirmations}, which an app that signed someone up calls to send the email that
 * confirms their address again, such as when it didn't arrive or the address was mistyped.
 */
@RestController
@Tag(name = "Emails", description = "The email that confirms a sign-up's address.")
class EmailConfirmationsController {

    /**
     * Room for the longest address, with JSON around it.
     */
    private static final long MAX_BODY_BYTES = 1024;

    private final AppSignUps signUps;
    private final JsonBodies json;

    EmailConfirmationsController(AppSignUps signUps, JsonBodies json) {
        this.signUps = signUps;
        this.json = json;
    }

    /**
     * Spring Security doesn't check this endpoint's token, which {@link AppSignUps#resendConfirmation} reads itself.
     */
    @PostMapping("/api/v1/emails/confirmations")
    @SecurityRequirement(name = "oauth2")
    @Operation(
            operationId = "resendConfirmation",
            summary = "Resend the confirmation email",
            description = """
                    Emails a new link to confirm the address of the sign-up that `POST /api/v1/accounts` returned \
                    this token for, while it waits for the address to be confirmed. With `email`, the link goes to \
                    that address, which the sign-up uses from then on. The earlier link stops working, and the new one \
                    expires when it would have, a day after the sign-up. The token's scopes don't matter. Each \
                    sign-up can ask for 5 emails an hour, and a request with `email` also counts toward the limit \
                    of 5 sign-ups an hour from one address.

                    Differences from Mastodon: a sign-up whose link expired is gone, so its token gets 401, a \
                    failure to send gets 503, and emails are in English.""",
            externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "emails/#confirmation"),
            responses = {
                    @ApiResponse(responseCode = "200", description = "An empty object."),
                    @ApiResponse(responseCode = "401", description = """
                            The token is missing or invalid, or has been revoked, or its sign-up expired or was \
                            rejected."""),
                    @ApiResponse(responseCode = "403", description = """
                            The token has no user, or its account exists, or its sign-up has already confirmed its \
                            address."""),
                    @ApiResponse(responseCode = "413", description = "The body is too large."),
                    @ApiResponse(responseCode = "422", description = """
                            `email` is invalid or taken, or its provider is blocked. `details` says which, with Mastodon's codes."""),
                    @ApiResponse(responseCode = "429", description = """
                            The sign-up has asked for too many emails, or, with `email`, too many sign-ups came from \
                            this address.""",
                            headers = @Header(name = "Retry-After", description = "Seconds before retrying.",
                                    schema = @Schema(type = "integer"))),
                    @ApiResponse(responseCode = "503", description = """
                            The email couldn't be sent, or the server couldn't look up the address's mail servers. The earlier link and address still work.""")
            })
    @RequestBody(content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ConfirmationBody.class)))
    Map<String, Object> resend(HttpServletRequest request) throws IOException {
        signUps.resendConfirmation(request, RequestParameters.string(json.readAny(request, MAX_BODY_BYTES), "email"));
        return Map.of();
    }

    @ExceptionHandler
    ResponseEntity<Map<String, String>> invalidToken(InvalidAccessTokenException e) {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .header(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
                .body(Map.of("error", e.getMessage()));
    }

    @ExceptionHandler
    ResponseEntity<Map<String, String>> refused(ConfirmationRefusedException e) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("error", e.getMessage()));
    }

    @ExceptionHandler
    ResponseEntity<Map<String, Object>> invalid(InvalidSignUpException e) {
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_CONTENT)
                .body(Map.of("error", e.getMessage(), "details", e.details()));
    }

    @ExceptionHandler
    ResponseEntity<Map<String, String>> tooMany(SignUpLimitException e) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header(HttpHeaders.RETRY_AFTER, e.retryAfterSeconds())
                .body(Map.of("error", e.getMessage()));
    }

    @ExceptionHandler
    ResponseEntity<Map<String, String>> unavailable(SignUpUnavailableException e) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of("error", e.getMessage()));
    }

    @ExceptionHandler
    ResponseEntity<Map<String, String>> invalidRequest(InvalidRequestException e) {
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_CONTENT).body(Map.of("error", e.getMessage()));
    }

    @ExceptionHandler
    ResponseEntity<Map<String, String>> tooLarge(RequestTooLargeException e) {
        return ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE).body(Map.of("error", "Request body is too large"));
    }

    /**
     * Only documents the body.
     */
    @Schema(name = "EmailConfirmation")
    private record ConfirmationBody(
            @Schema(description = "The address to send the link to, and to use from then on, instead of the one given "
                    + "when signing up.")
            String email) {
    }
}
