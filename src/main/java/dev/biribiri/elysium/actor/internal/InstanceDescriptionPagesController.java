package dev.biribiri.elysium.actor.internal;

import dev.biribiri.elysium.actor.InstanceDescription;
import jakarta.servlet.http.HttpServletResponse;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * The admin page for editing the server's extended description.
 */
@Controller
class InstanceDescriptionPagesController {

    private static final String PATH = "/admin/description";
    private static final String TEMPLATE = "admin-description";
    private static final int MAX_TEXT_LENGTH = 5000;

    private final InstanceDescription description;

    InstanceDescriptionPagesController(InstanceDescription description) {
        this.description = description;
    }

    @GetMapping(PATH)
    String show(Model model) {
        return page(model, description.get().text(), null);
    }

    @PostMapping(PATH)
    String save(@RequestParam("text") String submittedText, Model model, HttpServletResponse response) {
        // Browsers submit CRLF even though the textarea counts each line break as one character.
        var text = submittedText.replace("\r\n", "\n").replace('\r', '\n');
        if (text.length() > MAX_TEXT_LENGTH) {
            response.setStatus(HttpStatus.UNPROCESSABLE_CONTENT.value());
            return page(model, text, "The description can't be longer than %d characters.".formatted(MAX_TEXT_LENGTH));
        }
        if (text.indexOf(0) >= 0) {
            response.setStatus(HttpStatus.UNPROCESSABLE_CONTENT.value());
            return page(model, text.replace("\u0000", ""), "The description contains invalid characters.");
        }
        description.save(text);
        return "redirect:" + PATH;
    }

    private static String page(Model model, String text, @Nullable String error) {
        // HTML parsers discard one newline immediately after the opening textarea tag.
        model.addAttribute("text", text.startsWith("\n") ? "\n" + text : text);
        model.addAttribute("maxTextLength", MAX_TEXT_LENGTH);
        model.addAttribute("error", error);
        return TEMPLATE;
    }
}
