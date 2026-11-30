package dev.biribiri.elysium.federation.webfinger;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.jspecify.annotations.Nullable;

import java.net.URI;
import java.util.List;

/**
 * A JSON Resource Descriptor (RFC 7033), such as a WebFinger response.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record JsonResourceDescriptor(@Nullable String subject, @Nullable List<URI> aliases, List<Link> links) {

    /**
     * The rels of the templates for following an account from another server's page, in a user's descriptor.
     */
    public static final String OSTATUS_SUBSCRIBE = "http://ostatus.org/schema/1.0/subscribe";
    public static final String FOLLOW_INTENT = "https://w3id.org/fep/3b86/Follow";

    /**
     * A descriptor that isn't about any particular subject, and only lists links.
     */
    public static JsonResourceDescriptor ofLinks(List<Link> links) {
        return new JsonResourceDescriptor(null, null, links);
    }

    /**
     * @param template a URI template, as RFC 7033 allows in place of {@code href}
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Link(String rel, @Nullable String type, @Nullable URI href, @Nullable String template) {

        public Link(String rel, @Nullable String type, URI href) {
            this(rel, type, href, null);
        }

        public Link(String rel, URI href) {
            this(rel, null, href);
        }

        public static Link template(String rel, String template) {
            return new Link(rel, null, null, template);
        }
    }
}
