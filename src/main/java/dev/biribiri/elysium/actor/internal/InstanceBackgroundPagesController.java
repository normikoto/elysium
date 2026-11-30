package dev.biribiri.elysium.actor.internal;

import dev.biribiri.elysium.actor.InstanceBackground;
import dev.biribiri.elysium.actor.InvalidBackgroundException;
import jakarta.servlet.http.HttpServletResponse;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;

/**
 * The admin page for the server's background. Everything under {@code /admin} is limited to admins and needs a CSRF
 * token, through the security configuration.
 */
@Controller
class InstanceBackgroundPagesController {

    private static final String PATH = "/admin/background";

    private final InstanceBackground background;

    InstanceBackgroundPagesController(InstanceBackground background) {
        this.background = background;
    }

    @GetMapping(PATH)
    String show(Model model) {
        return page(model);
    }

    @PostMapping(PATH)
    String replace(
            @RequestParam(required = false) @Nullable MultipartFile image,
            Model model,
            HttpServletResponse response) throws IOException {
        try {
            if (image == null || image.isEmpty()) {
                throw new InvalidBackgroundException("Choose an image");
            }
            // Before the file is read into memory, since Spring takes files as large as a video.
            background.checkImageSize(image.getSize());
            background.replace(image.getBytes());
            return "redirect:" + PATH;
        } catch (InvalidBackgroundException e) {
            response.setStatus(HttpStatus.UNPROCESSABLE_CONTENT.value());
            model.addAttribute("error", e.getMessage());
            return page(model);
        }
    }

    @PostMapping(PATH + "/delete")
    String remove() {
        background.remove();
        return "redirect:" + PATH;
    }

    private String page(Model model) {
        model.addAttribute("url", background.url().map(Object::toString).orElse(null));
        model.addAttribute("maxImageSize", background.describeMaxImageSize());
        return "admin-background";
    }
}
