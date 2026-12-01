package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.auth.TokenPrincipal;
import dev.biribiri.elysium.content.MediaAttachments;
import dev.biribiri.elysium.content.PollService;
import dev.biribiri.elysium.content.StatusService;
import dev.biribiri.elysium.content.StatusTranslation;
import io.swagger.v3.oas.annotations.ExternalDocumentation;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.parameters.RequestBody;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.jspecify.annotations.Nullable;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * Gives a status's text in another language, which its author or server gave, rather than translating it, so that
 * clients' buttons for Mastodon's translations show it.
 */
@RestController
@RequestMapping("/api/v1/statuses")
@Tag(name = "Statuses")
public class TranslationsController {

    /**
     * Room for the language, and anything else a client sends along with it.
     */
    private static final long BODY_BYTES = 4 * 1024;

    private final StatusService statuses;
    private final PollService polls;
    private final MediaAttachments attachments;
    private final JsonBodies json;

    TranslationsController(StatusService statuses, PollService polls, MediaAttachments attachments, JsonBodies json) {
        this.statuses = statuses;
        this.polls = polls;
        this.attachments = attachments;
        this.json = json;
    }

    @PostMapping("/{id}/translate")
    @PreAuthorize("hasAuthority('SCOPE_read:statuses')")
    @Operation(
            operationId = "translateStatus",
            summary = "View a status in another language",
            description = """
                    Gives the status's text and content warning in one of the other languages its author wrote it \
                    in, which its `translation_languages` lists. `lang` can be sent as a form, a query parameter, or \
                    JSON.

                    Differences from Mastodon:

                    - Nothing is translated by a service, so only a status whose `translatable` is true has any.
                    - `lang` picks one of those languages, and a language such as `pt` also finds `pt-BR`. Without \
                    `lang`, the first one that `Accept-Language` names is given, or else the first the status has.
                    - The poll's options and the attachments' descriptions are the status's own, and so is the \
                    content warning when the author didn't write one in this language.
                    - `provider` is the status's server, and `language` says which language this is.

                    """ + ApiDocs.NEEDS_USER,
            externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "statuses/#translate"),
            responses = {
                    @ApiResponse(responseCode = "200", description = "The status in the language."),
                    @ApiResponse(responseCode = "403", description = "The status has no other languages."),
                    @ApiResponse(responseCode = "404", description = ApiDocs.NOT_FOUND),
                    @ApiResponse(responseCode = "413", description = "The body is too large."),
                    @ApiResponse(responseCode = "422", description = """
                            The status isn't in `lang`, or the token has no user.""")
            })
    @RequestBody(content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = TranslateBody.class)))
    public TranslationResponse translate(
            @AuthenticationPrincipal TokenPrincipal token, @Parameter(description = ApiDocs.ID) @PathVariable String id,
            HttpServletRequest request) throws IOException {
        var viewer = token.actorId().orElseThrow(InvalidRequestException::requiresUser);
        // A JSON body hides the query string from readAny, and clients send lang in either.
        var fromBody = RequestParameters.string(json.readAny(request, BODY_BYTES), "lang");
        var lang = fromBody != null ? fromBody : request.getParameter("lang");
        var status = RequestParameters.uuid(id)
                .flatMap(statusId -> statuses.findVisible(statusId, Optional.of(viewer)))
                .map(found -> found.isReblog()
                        ? statuses.findVisible(Objects.requireNonNull(found.reblogOfId()), Optional.of(viewer))
                        .orElseThrow(RecordNotFoundException::new)
                        : found)
                .orElseThrow(RecordNotFoundException::new);
        var translations = statuses.findTranslations(status.id());
        var language = status.language();
        if (translations.isEmpty() || language == null) {
            throw new ForbiddenActionException();
        }
        StatusTranslation chosen;
        if (lang != null) {
            chosen = find(translations, lang).orElseThrow(() -> new InvalidRequestException(
                    "Validation failed: the status isn't in " + lang));
        } else {
            chosen = accepted(request).stream()
                    .map(locale -> find(translations, locale.toLanguageTag()))
                    .flatMap(Optional::stream)
                    .findFirst()
                    .orElse(translations.getFirst());
        }
        return TranslationResponse.of(chosen, status.spoilerText(), language, polls.find(status.id(), Optional.empty()).orElse(null),
                attachments.findByStatuses(List.of(status.id())).getOrDefault(status.id(), List.of()),
                Objects.requireNonNullElse(status.uri().getHost(), ""));
    }

    /**
     * Statuses keep their codes as they're sent, while clients name languages either way, so {@code pt} and
     * {@code pt-BR} find each other. An exact match comes first.
     */
    private static Optional<StatusTranslation> find(List<StatusTranslation> translations, String language) {
        var wanted = language.toLowerCase(Locale.ROOT);
        var primary = wanted.split("-", 2)[0];
        return translations.stream()
                .filter(translation -> translation.language().equalsIgnoreCase(wanted))
                .findFirst()
                .or(() -> translations.stream()
                        .filter(translation -> {
                            var code = translation.language().toLowerCase(Locale.ROOT);
                            return code.split("-", 2)[0].equals(primary);
                        })
                        .findFirst());
    }

    /**
     * The servlet container makes up the server's own locale when there's no {@code Accept-Language}, which says
     * nothing about the user.
     */
    private static List<Locale> accepted(HttpServletRequest request) {
        return request.getHeader("Accept-Language") == null ? List.of() : Collections.list(request.getLocales());
    }

    /**
     * Only documents the body, which is read by hand.
     */
    @Schema(name = "Translate")
    private record TranslateBody(
            @Schema(description = """
                    The language to give the status in, as an ISO 639 code. Missing means the first one that \
                    `Accept-Language` names.""")
            @Nullable String lang) {
    }
}
