package dev.biribiri.elysium.api.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import dev.biribiri.elysium.actor.InstanceBackground;
import io.swagger.v3.oas.annotations.ExternalDocumentation;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

/**
 * Pleroma's settings for the frontends it serves, which pleroma-fe and akkoma-fe read when they start, over their own
 * defaults.
 */
@RestController
@Tag(name = "Instance")
public class FrontendConfigurationsController {

    private final InstanceBackground background;

    FrontendConfigurationsController(InstanceBackground background) {
        this.background = background;
    }

    @GetMapping("/api/pleroma/frontend_configurations")
    @Operation(
            operationId = "getFrontendConfigurations",
            summary = "View the settings for Pleroma's frontends",
            description = """
                    `pleroma_fe.background` is the server's background, which admins set on the \
                    `/admin/background` page. It's left out when there isn't one, so that the frontend keeps its own.

                    Differences from Pleroma: there are no other settings, and no other frontends' sections.""",
            externalDocs = @ExternalDocumentation(
                    url = "https://docs.akkoma.dev/stable/configuration/static_dir/#background"),
            responses = @ApiResponse(responseCode = "200", description = "The settings, by frontend."))
    public FrontendConfigurations frontendConfigurations() {
        return new FrontendConfigurations(
                new PleromaFe(background.url().map(Object::toString).orElse(null)));
    }

    @Schema(name = "FrontendConfigurations")
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record FrontendConfigurations(PleromaFe pleromaFe) {
    }

    /**
     * @param background left out rather than null, since the frontend would use a null in place of its own
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(name = "PleromaFeConfiguration")
    record PleromaFe(
            @Schema(description = "The URL of the server's background, if it has one.")
            @Nullable String background) {
    }
}
