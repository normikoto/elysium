package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.actor.IdPage;
import dev.biribiri.elysium.auth.TokenPrincipal;
import dev.biribiri.elysium.notification.NotificationFilter;
import org.jspecify.annotations.Nullable;
import org.springframework.util.MultiValueMap;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * Reads the parameters that the notification, notification request, and conversation endpoints share.
 */
final class NotificationRequests {
    private NotificationRequests() {
    }

    static UUID viewer(TokenPrincipal token) {
        return token.actorId().orElseThrow(InvalidRequestException::requiresUser);
    }

    static UUID id(String id) {
        return RequestParameters.uuid(id).orElseThrow(RecordNotFoundException::new);
    }

    static @Nullable UUID cursor(MultiValueMap<String, String> values, String name) {
        var value = values.getFirst(name);
        return value == null || value.isEmpty() ? null : RequestParameters.uuid(value)
                .orElseThrow(() -> new InvalidRequestException("Validation failed: " + name + " is not valid"));
    }

    static IdPage page(MultiValueMap<String, String> values) {
        return RequestParameters.page(values.getFirst("limit"), values.getFirst("max_id"), values.getFirst("since_id"),
                values.getFirst("min_id"), PageLimits.NOTIFICATIONS, PageLimits.MAX_NOTIFICATIONS);
    }

    static IdPage conversationPage(MultiValueMap<String, String> values) {
        return RequestParameters.page(values.getFirst("limit"), values.getFirst("max_id"), values.getFirst("since_id"),
                values.getFirst("min_id"), PageLimits.CONVERSATIONS, PageLimits.MAX_CONVERSATIONS);
    }

    static int countLimit(MultiValueMap<String, String> values) {
        return RequestParameters.number("limit", values.getFirst("limit"), 100);
    }

    static NotificationFilter filter(MultiValueMap<String, String> values) {
        return filter(values, false);
    }

    /**
     * @param byAccount whether asking for one sender's notifications includes the filtered ones, as it does in Mastodon's
     *                  v1 API, where its web interface reads a request's notifications that way
     */
    static NotificationFilter filter(MultiValueMap<String, String> values, boolean byAccount) {
        var account = cursor(values, "account_id");
        var includeFiltered = RequestParameters.flag(values.getFirst("include_filtered")) || (byAccount && account != null);
        // Pleroma's include_types names the same thing as Mastodon's types, so a client that sends both gets either.
        var types = Stream.concat(array(values, "types").stream(), array(values, "include_types").stream()).distinct().toList();
        return new NotificationFilter(types, array(values, "exclude_types"), array(values, "exclude_visibilities"), account,
                includeFiltered);
    }

    /**
     * Reads Pleroma's {@code ids} from a JSON body, a form, or the query, leaving out those that aren't UUIDs, which
     * can't name a notification.
     *
     * @throws InvalidRequestException if there are none at all
     */
    static List<UUID> notificationIds(Map<String, Object> parameters) {
        var value = parameters.containsKey("ids[]") ? parameters.get("ids[]") : parameters.get("ids");
        List<?> ids = value instanceof List<?> list ? list : value == null ? List.of() : List.of(value);
        if (ids.isEmpty()) throw new InvalidRequestException("Validation failed: ids is missing");
        return ids.stream().map(id -> id instanceof String string ? RequestParameters.uuid(string) : Optional.<UUID>empty())
                .flatMap(Optional::stream).distinct().toList();
    }

    static List<UUID> ids(MultiValueMap<String, String> values) {
        return array(values, "id").stream().map(RequestParameters::uuid).flatMap(Optional::stream).distinct().toList();
    }

    static IdPage requestPage(MultiValueMap<String, String> values) {
        return RequestParameters.page(values.getFirst("limit"), values.getFirst("max_id"), values.getFirst("since_id"),
                values.getFirst("min_id"), PageLimits.NOTIFICATION_REQUESTS, PageLimits.MAX_NOTIFICATION_REQUESTS);
    }

    static List<String> array(MultiValueMap<String, String> values, String name) {
        return values.getOrDefault(name + "[]", values.getOrDefault(name, List.of()));
    }

    static boolean partial(MultiValueMap<String, String> values) {
        var expand = values.getFirst("expand_accounts");
        if (expand == null || expand.equals("full")) return false;
        if (expand.equals("partial_avatars")) return true;
        throw new InvalidRequestException("Validation failed: expand_accounts must be full or partial_avatars");
    }

    static Map<String, List<String>> filters(MultiValueMap<String, String> values) {
        var result = new LinkedHashMap<String, List<String>>();
        for (var name : List.of("types", "include_types", "exclude_types", "exclude_visibilities", "grouped_types",
                "supported_types")) {
            var array = array(values, name);
            if (!array.isEmpty()) result.put(name + "[]", array);
        }
        for (var name : List.of("account_id", "include_filtered", "expand_accounts")) {
            if (values.containsKey(name)) result.put(name, values.get(name));
        }
        return result;
    }
}
