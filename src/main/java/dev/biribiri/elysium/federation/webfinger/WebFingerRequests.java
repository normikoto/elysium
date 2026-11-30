package dev.biribiri.elysium.federation.webfinger;

import dev.biribiri.elysium.actor.InstanceProperties;
import dev.biribiri.elysium.federation.http.FederationHttpClient;
import dev.biribiri.elysium.federation.vocab.ActivityStreams;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.util.UriUtils;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Asks another server's WebFinger about an address. The answer comes from whichever server the address names, so callers
 * treat it as a hint and check whatever it points to.
 */
@Component
public class WebFingerRequests {

    private static final Logger log = LoggerFactory.getLogger(WebFingerRequests.class);

    static final Pattern USERNAME = Pattern.compile("[^\\s@/?#%]{1,255}");
    static final Pattern DOMAIN = Pattern.compile("[A-Za-z0-9.-]{1,253}(:[0-9]{1,5})?");
    private static final String JRD_ACCEPT = "application/jrd+json, application/json";
    private static final int MAX_REDIRECTS = 3;
    private static final Set<String> ACTOR_LINK_TYPES = Set.of(ActivityStreams.ACTIVITY_JSON, ActivityStreams.LD_JSON);

    private final FederationHttpClient http;
    private final JsonMapper json;

    public WebFingerRequests(FederationHttpClient http, JsonMapper json) {
        this.http = http;
        this.json = json;
    }

    public static boolean isAddress(String username, String domain) {
        if (!USERNAME.matcher(username).matches() || username.chars().anyMatch(Character::isISOControl)
                || !DOMAIN.matcher(domain).matches()) {
            return false;
        }
        var authority = URI.create("https://" + domain);
        return authority.getHost() != null && authority.getPort() != 0 && authority.getPort() <= 65535;
    }

    /**
     * Checks an address read from the actor's own document. The account domain has to point back to the exact actor ID.
     */
    public Optional<String> verifiedAddress(URI actor, String value, InstanceProperties instance) {
        var address = value.regionMatches(true, 0, "acct:", 0, 5) ? value.substring(5) : value;
        var at = address.indexOf('@');
        if (at < 0) {
            return Optional.empty();
        }
        var username = address.substring(0, at);
        var domain = address.substring(at + 1).toLowerCase(Locale.ROOT);
        if (instance.isLocalDomain(domain)) {
            return Optional.empty();
        }
        return lookUp(username, domain)
                .flatMap(WebFingerRequests::actorLink)
                .filter(link -> link.toString().equals(actor.toString()))
                .map(_ -> username + "@" + domain);
    }

    /**
     * @return the first HTTPS self link to an ActivityPub document, if there is one
     */
    public static Optional<URI> actorLink(JsonNode descriptor) {
        return descriptor.path("links").valueStream()
                .filter(link -> "self".equals(link.path("rel").stringValue(null)))
                .filter(link -> ACTOR_LINK_TYPES.contains(link.path("type").stringValue("")))
                .flatMap(link -> httpsUri(link.path("href").stringValue("")).stream())
                .findFirst();
    }

    private static Optional<URI> httpsUri(String value) {
        try {
            var uri = new URI(value);
            if ("https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null && uri.getRawUserInfo() == null) {
                return Optional.of(uri);
            }
        } catch (URISyntaxException ignored) {
            // An unusable link says nothing about an actor.
        }
        return Optional.empty();
    }

    /**
     * @return the descriptor, or empty if the server couldn't be reached or didn't give one
     */
    public Optional<JsonNode> lookUp(String username, String domain) {
        if (!isAddress(username, domain)) {
            return Optional.empty();
        }
        var resource = UriUtils.encodeQueryParam("acct:" + username + "@" + domain, StandardCharsets.UTF_8)
                .replace("+", "%2B");
        var url = URI.create("https://" + domain + "/.well-known/webfinger?resource=" + resource);
        FederationHttpClient.Response response;
        try {
            response = fetch(url);
        } catch (IOException e) {
            log.debug("Couldn't look up {}@{}: {}", username, domain, e.getMessage());
            return Optional.empty();
        }
        if (response.status() != 200) {
            log.debug("Looking up {}@{} returned {}", username, domain, response.status());
            return Optional.empty();
        }
        try {
            return Optional.of(json.readTree(response.body()));
        } catch (JacksonException e) {
            return Optional.empty();
        }
    }

    private FederationHttpClient.Response fetch(URI url) throws IOException {
        var current = url;
        for (var redirects = 0; ; redirects++) {
            var response = http.get(current, JRD_ACCEPT, new HttpHeaders());
            var location = response.redirectLocation();
            if (location == null) {
                return response;
            }
            if (redirects == MAX_REDIRECTS) {
                throw new IOException("Too many WebFinger redirects");
            }
            current = resolveRedirect(current, location)
                    .orElseThrow(() -> new IOException("Invalid WebFinger redirect"));
        }
    }

    private static Optional<URI> resolveRedirect(URI base, String location) {
        try {
            return httpsUri(base.resolve(location).toString());
        } catch (IllegalArgumentException ignored) {
            return Optional.empty();
        }
    }
}
