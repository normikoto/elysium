package dev.biribiri.elysium.web;

import dev.biribiri.elysium.actor.InstanceBranding;
import org.jspecify.annotations.Nullable;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

import java.security.Principal;

/**
 * What the bar at the top of every page, and its tab, show. This applies to every module's controllers, since they all render their
 * pages with the same layout.
 */
@ControllerAdvice
class SiteHeader {

    private final InstanceBranding branding;

    SiteHeader(InstanceBranding branding) {
        this.branding = branding;
    }

    @ModelAttribute
    void addTo(Model model, @Nullable Principal principal) {
        var site = branding.current();
        model.addAttribute("siteName", site.name());
        model.addAttribute("siteIcon", site.iconUrl());
        model.addAttribute("signedIn", principal != null);
    }
}
