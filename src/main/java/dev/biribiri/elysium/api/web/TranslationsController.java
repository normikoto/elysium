package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.auth.TokenPrincipal;
import dev.biribiri.elysium.content.MediaAttachment;
import dev.biribiri.elysium.content.MediaAttachments;
import dev.biribiri.elysium.content.Poll;
import dev.biribiri.elysium.content.PollService;
import dev.biribiri.elysium.content.Status;
import dev.biribiri.elysium.content.StatusService;
import dev.biribiri.elysium.content.StatusTranslation;
import dev.biribiri.elysium.translation.LanguageCodes;
import dev.biribiri.elysium.translation.TranslationUnavailableException;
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
import org.springframework.beans.factory.annotation.Value;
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
 * Gives a status in another language: as its author or server wrote it, or else from the server's translation service.
 * An author's own words are always used over a machine's.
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
    private final StatusTranslator translator;
    private final String mainLanguage;

    TranslationsController(StatusService statuses, PollService polls, MediaAttachments attachments, JsonBodies json,
                           StatusTranslator translator, @Value("${elysium.instance.languages:en}") List<String> languages) {
        this.translator = translator;
        this.mainLanguage = InstanceController.languages(languages).getFirst();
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
                    Gives the status in one of the other languages its author wrote it in, which its \
                    `translation_languages` lists, or else translated by the server's translation service, if the \
                    admin has set one up. `GET /api/v1/instance/translation_languages` lists the service's languages. \
                    `lang` can be sent as a form, a query parameter, or JSON.

                    Differences from Mastodon:

                    - `lang` picks the language, and a language such as `pt` also finds `pt-BR`. Without `lang`, the \
                    first available one that `Accept-Language` names is given, or else the first the author wrote, or \
                    the server's main language.
                    - The service only translates public and unlisted statuses that aren't local-only.
                    - In the author's translations, the poll's options and the attachments' descriptions are the \
                    status's own, and so is the content warning when the author didn't write one in this language. \
                    `provider` is the status's server.
                    - `language` says which language this is.

                    """ + ApiDocs.NEEDS_USER,
            externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "statuses/#translate"),
            responses = {
                    @ApiResponse(responseCode = "200", description = "The status in the language."),
                    @ApiResponse(responseCode = "403", description = "The status can't be translated."),
                    @ApiResponse(responseCode = "404", description = ApiDocs.NOT_FOUND),
                    @ApiResponse(responseCode = "413", description = "The body is too large."),
                    @ApiResponse(responseCode = "422", description = """
                            The status isn't available in `lang`, or the token has no user."""),
                    @ApiResponse(responseCode = "429", description = """
                            The account has asked for too many new translations. `Retry-After` says when to retry."""),
                    @ApiResponse(responseCode = "503", description = """
                            The translation service isn't available. Without `lang`, a status its author wrote in \
                            other languages gives one of those instead.""")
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
        var language = status.language();
        // A status whose language isn't known has no translations by its author.
        var written = language == null ? List.<StatusTranslation>of() : statuses.findTranslations(status.id());
        var poll = polls.find(status.id(), Optional.empty()).orElse(null);
        var media = attachments.findByStatuses(List.of(status.id())).getOrDefault(status.id(), List.of());
        var byMachine = translator.accepts(status, poll, media);
        if (written.isEmpty() && !byMachine) {
            throw new ForbiddenActionException();
        }
        var wanted = lang != null ? List.of(lang) : accepted(request).stream().map(Locale::toLanguageTag).toList();
        for (var candidate : wanted) {
            var found = find(written, candidate);
            if (found.isPresent()) {
                return written(found.get(), status, poll, media);
            }
            try {
                if (byMachine && translator.supports(status, candidate)) {
                    return translator.translate(viewer, status, poll, media, candidate);
                }
            } catch (TranslationUnavailableException e) {
                // Without lang, the author's own text will do, and it doesn't need the service.
                if (lang != null || written.isEmpty()) {
                    throw e;
                }
                byMachine = false;
            }
        }
        if (lang == null && !written.isEmpty()) {
            return written(written.getFirst(), status, poll, media);
        }
        if (lang == null && translator.supports(status, mainLanguage)) {
            return translator.translate(viewer, status, poll, media, mainLanguage);
        }
        throw new InvalidRequestException("Validation failed: the status isn't available in "
                + (lang == null ? "any of the languages asked for" : lang));
    }

    private static TranslationResponse written(
            StatusTranslation translation, Status status, @Nullable Poll poll, List<MediaAttachment> media) {
        return TranslationResponse.of(translation, status.spoilerText(), Objects.requireNonNull(status.language()), poll,
                media, Objects.requireNonNullElse(status.uri().getHost(), ""));
    }

    private static Optional<StatusTranslation> find(List<StatusTranslation> translations, String language) {
        return LanguageCodes.find(translations.stream().map(StatusTranslation::language).toList(), language)
                .flatMap(code -> translations.stream()
                        .filter(translation -> translation.language().equals(code)).findFirst());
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
                    The language to give the status in, as an ISO 639 code. Missing means the first available \
                    one that `Accept-Language` names.""")
            @Nullable String lang) {
    }
}
