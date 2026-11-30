package dev.biribiri.elysium.federation.nodeinfo;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.jspecify.annotations.Nullable;

import java.net.URI;
import java.util.List;
import java.util.Map;

/**
 * A NodeInfo document, following version 2.0 or 2.1 of the schema.
 */
public record NodeInfo(
        String version,
        Software software,
        List<String> protocols,
        Services services,
        boolean openRegistrations,
        Usage usage,
        Map<String, Object> metadata) {

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Software(String name, String version, @Nullable URI repository) {
    }

    public record Services(List<String> inbound, List<String> outbound) {
    }

    public record Usage(Users users, long localPosts) {
    }

    /**
     * @param activeMonth    null when the server doesn't publish how many accounts are active, which the schema allows
     * @param activeHalfyear null in the same case
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Users(long total, @Nullable Long activeMonth, @Nullable Long activeHalfyear) {
    }
}
