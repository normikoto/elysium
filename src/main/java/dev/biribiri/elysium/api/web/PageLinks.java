package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.actor.InstanceProperties;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.util.UriComponentsBuilder;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Builds the {@code Link} header that points to the pages around a page of results.
 */
final class PageLinks {

    private PageLinks() {
    }

    /**
     * Adds the header, if there's anything to link to. Any non-empty page links both ways, even when it isn't full and has
     * nothing older after it, since akkoma-fe fails to load a page that has only one of the links. Clients use the link to
     * newer results to poll for them.
     *
     * @param filters the request's parameters to repeat in those links, leaving out the page cursors
     * @param found   the IDs of the results on this page, newest first, as UUIDs or numbers
     */
    static void addTo(
            ResponseEntity.BodyBuilder response,
            InstanceProperties instance,
            String path,
            Map<String, ?> filters,
            int limit,
            List<?> found) {
        var base = UriComponentsBuilder.fromUri(instance.resolve(path)).queryParam("limit", limit);
        filters.forEach((name, value) -> {
            if (value instanceof java.util.Collection<?> values) {
                base.queryParam(name, values);
            } else {
                base.queryParam(name, value);
            }
        });
        var links = new ArrayList<String>();
        if (!found.isEmpty()) {
            links.add(link(base, "max_id", found.getLast(), "next"));
            links.add(link(base, "min_id", found.getFirst(), "prev"));
        }
        if (!links.isEmpty()) {
            response.header(HttpHeaders.LINK, String.join(", ", links));
        }
    }

    static void addOffsetTo(ResponseEntity.BodyBuilder response, InstanceProperties instance, String path,
                            int limit, int offset, int found) {
        var base = UriComponentsBuilder.fromUri(instance.resolve(path)).queryParam("limit", limit);
        var links = new ArrayList<String>();
        if (found == limit && offset <= Integer.MAX_VALUE - limit) {
            links.add(link(base, "offset", offset + limit, "next"));
        }
        if (offset > 0) {
            links.add(link(base, "offset", Math.max(0, offset - limit), "prev"));
        }
        if (!links.isEmpty()) {
            response.header(HttpHeaders.LINK, String.join(", ", links));
        }
    }

    private static String link(UriComponentsBuilder base, String parameter, Object value, String relation) {
        // Spring leaves a plus sign as it is, but it's read back as a space. Only the query can have one.
        var uri = base.cloneBuilder().queryParam(parameter, value).encode().build().toUriString().replace("+", "%2B");
        return "<%s>; rel=\"%s\"".formatted(uri, relation);
    }
}
