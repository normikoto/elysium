package dev.biribiri.elysium.web;

import dev.biribiri.elysium.actor.InstanceBranding;
import org.jspecify.annotations.Nullable;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.thymeleaf.context.LazyContextVariable;

import java.net.URI;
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
        // This runs before every controller's handlers, including the API's and the inbox's, which render no page. So
        // the branding is read only once a template shows it, and then only once for both attributes.
        var site = new LazyContextVariable<InstanceBranding.Current>() {
            @Override
            protected InstanceBranding.Current loadValue() {
                return branding.current();
            }
        };
        model.addAttribute("siteName", new LazyContextVariable<String>() {
            @Override
            protected String loadValue() {
                return site.getValue().name();
            }
        });
        model.addAttribute("siteIcon", new LazyContextVariable<@Nullable URI>() {
            @Override
            protected @Nullable URI loadValue() {
                return site.getValue().iconUrl();
            }
        });
        model.addAttribute("signedIn", principal != null);
    }
}
