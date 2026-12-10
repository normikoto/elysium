package dev.biribiri.elysium.actor.internal;

import dev.biribiri.elysium.actor.InstanceBranding;
import dev.biribiri.elysium.actor.InstanceProperties;
import dev.biribiri.elysium.actor.InvalidBrandingException;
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
 * The admin page for the server's name, short description, icon, and thumbnail. Everything under {@code /admin} is
 * limited to admins and needs a CSRF token, through the security configuration.
 */
@Controller
class InstanceBrandingPagesController {

    private static final String PATH = "/admin/branding";

    private final InstanceBranding branding;
    private final InstanceProperties instance;

    InstanceBrandingPagesController(InstanceBranding branding, InstanceProperties instance) {
        this.branding = branding;
        this.instance = instance;
    }

    @GetMapping(PATH)
    String show(Model model) {
        var current = branding.current();
        return page(model, current.savedName(), current.shortDescription());
    }

    @PostMapping(PATH)
    String saveText(
            @RequestParam(defaultValue = "") String name,
            @RequestParam(defaultValue = "") String shortDescription,
            Model model,
            HttpServletResponse response) {
        try {
            branding.saveText(name, shortDescription);
            return "redirect:" + PATH;
        } catch (InvalidBrandingException e) {
            // What the admin typed is kept, so they can shorten it rather than type it again.
            return invalid(e, model, response, name, shortDescription);
        }
    }

    @PostMapping(PATH + "/icon")
    String replaceIcon(
            @RequestParam(required = false) @Nullable MultipartFile image,
            Model model,
            HttpServletResponse response) throws IOException {
        try {
            branding.replaceIcon(read(image));
            return "redirect:" + PATH;
        } catch (InvalidBrandingException e) {
            return invalid(e, model, response);
        }
    }

    @PostMapping(PATH + "/thumbnail")
    String replaceThumbnail(
            @RequestParam(required = false) @Nullable MultipartFile image,
            Model model,
            HttpServletResponse response) throws IOException {
        try {
            branding.replaceThumbnail(read(image));
            return "redirect:" + PATH;
        } catch (InvalidBrandingException e) {
            return invalid(e, model, response);
        }
    }

    @PostMapping(PATH + "/icon/delete")
    String removeIcon() {
        branding.removeIcon();
        return "redirect:" + PATH;
    }

    @PostMapping(PATH + "/thumbnail/delete")
    String removeThumbnail() {
        branding.removeThumbnail();
        return "redirect:" + PATH;
    }

    private byte[] read(@Nullable MultipartFile image) throws IOException {
        if (image == null || image.isEmpty()) {
            throw new InvalidBrandingException("Choose an image");
        }
        // Before the file is read into memory, since Spring takes files as large as a video.
        branding.checkImageSize(image.getSize());
        return image.getBytes();
    }

    private String invalid(InvalidBrandingException e, Model model, HttpServletResponse response) {
        var current = branding.current();
        return invalid(e, model, response, current.savedName(), current.shortDescription());
    }

    private String invalid(InvalidBrandingException e, Model model, HttpServletResponse response,
                           String name, String shortDescription) {
        response.setStatus(HttpStatus.UNPROCESSABLE_CONTENT.value());
        model.addAttribute("error", e.getMessage());
        return page(model, name, shortDescription);
    }

    private String page(Model model, String name, String shortDescription) {
        var current = branding.current();
        model.addAttribute("domain", instance.accountDomain());
        model.addAttribute("name", name);
        model.addAttribute("shortDescription", shortDescription);
        model.addAttribute("iconUrl", current.iconUrl());
        model.addAttribute("thumbnailUrl", current.thumbnailUrl());
        model.addAttribute("maxNameLength", InstanceBranding.MAX_NAME_LENGTH);
        model.addAttribute("maxShortDescriptionLength", InstanceBranding.MAX_SHORT_DESCRIPTION_LENGTH);
        model.addAttribute("maxImageSize", branding.describeMaxImageSize());
        return "admin-branding";
    }
}
