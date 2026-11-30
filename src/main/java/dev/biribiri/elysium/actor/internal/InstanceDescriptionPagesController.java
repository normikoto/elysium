package dev.biribiri.elysium.actor.internal;

import dev.biribiri.elysium.actor.InstanceDescription;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

@Controller
class InstanceDescriptionPagesController {

    private static final String PATH = "/admin/description";
    private static final String TEMPLATE = "admin-description";

    private final InstanceDescription description;

    InstanceDescriptionPagesController(InstanceDescription description) {
        this.description = description;
    }

    @GetMapping(PATH)
    String show(Model model) {
        model.addAttribute("text", description.get().text());
        return TEMPLATE;
    }

    @PostMapping(PATH)
    String save(@RequestParam String text, Model model, HttpServletResponse response) {
        if (text.indexOf(0) >= 0) {
            response.setStatus(HttpStatus.UNPROCESSABLE_CONTENT.value());
            model.addAttribute("error", "The description contains invalid characters.");
            model.addAttribute("text", text.replace("\u0000", ""));
            return TEMPLATE;
        }
        description.save(text);
        return "redirect:" + PATH;
    }
}
