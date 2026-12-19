package dev.biribiri.elysium.auth;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.ui.Model;

import java.util.List;
import java.util.UUID;

/**
 * Changes a signed-in user's account. Password checks count against the same limits as logging in.
 */
public interface AccountSettings {

    void changePassword(UUID id, HttpServletRequest request, @Nullable String password,
                        @Nullable String replacement, @Nullable String confirmation);

    void changeEmail(UUID id, HttpServletRequest request, @Nullable String password, @Nullable String email);

    void delete(UUID id, HttpServletRequest request, @Nullable String password);

    void move(UUID id, HttpServletRequest request, @Nullable String password, @Nullable String target);

    List<String> aliases(UUID id);

    void addAlias(UUID id, @Nullable String address);

    void removeAlias(UUID id, @Nullable String address);

    /** A refusal safe to show to the account holder. */
    class Refused extends RuntimeException {
        private final HttpStatus status;
        private final @Nullable String retryAfter;

        public Refused(HttpStatus status, String message) {
            this(status, message, null);
        }

        public Refused(HttpStatus status, String message, @Nullable String retryAfter) {
            super(message);
            this.status = status;
            this.retryAfter = retryAfter;
        }

        public void report(HttpServletResponse response, Model model) {
            response.setStatus(status.value());
            if (retryAfter != null) {
                response.setHeader(HttpHeaders.RETRY_AFTER, retryAfter);
            }
            model.addAttribute("error", getMessage());
        }

        public HttpStatus status() {
            return status;
        }

        public @Nullable String retryAfter() {
            return retryAfter;
        }
    }
}
