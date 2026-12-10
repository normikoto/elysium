package dev.biribiri.elysium.notification;

import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.UUID;

/**
 * @param excludeVisibilities visibilities of statuses whose notifications are left out, which keeps those with no status
 * @param includeFiltered     whether notifications that a {@link NotificationPolicy} filtered are included
 */
public record NotificationFilter(List<String> types, List<String> excludeTypes, List<String> excludeVisibilities,
                                 @Nullable UUID accountId, boolean includeFiltered) {
    public NotificationFilter {
        types = types == null ? List.of() : List.copyOf(types);
        excludeTypes = excludeTypes == null ? List.of() : List.copyOf(excludeTypes);
        excludeVisibilities = excludeVisibilities == null ? List.of() : List.copyOf(excludeVisibilities);
    }

    public NotificationFilter withoutFiltered() {
        return new NotificationFilter(types, excludeTypes, excludeVisibilities, accountId, false);
    }
}
