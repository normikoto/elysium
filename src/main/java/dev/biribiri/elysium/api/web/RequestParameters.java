package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.actor.IdPage;
import dev.biribiri.elysium.actor.NumberPage;
import dev.biribiri.elysium.actor.Ids;
import dev.biribiri.elysium.auth.TokenPrincipal;
import dev.biribiri.elysium.content.StatusOrigin;
import dev.biribiri.elysium.moderation.ReportFilter;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Parses request values. Controllers take these as strings, because Spring would otherwise reject a malformed value with
 * a 400 before the authorization check runs.
 */
final class RequestParameters {

    private static final Set<String> FALSE_VALUES = Set.of("0", "f", "false", "off");

    /**
     * Longer would overflow, and nothing needs to last for longer.
     */
    private static final long MAX_EXPIRES_IN = Duration.ofDays(100 * 365).toSeconds();

    private RequestParameters() {
    }

    /**
     * Parses an ID, or returns empty if it's missing or isn't one.
     */
    static Optional<UUID> uuid(@Nullable String value) {
        return Ids.parse(value);
    }

    /**
     * Reads IDs from {@code id[]} and {@code id}, in the order given, leaving out duplicates and malformed values.
     *
     * @param max the most distinct raw values accepted before rejecting the request with 422
     */
    static List<UUID> ids(@Nullable List<String> bracketed, @Nullable List<String> plain, int max) {
        var requested = new ArrayList<String>();
        if (bracketed != null) {
            requested.addAll(bracketed);
        }
        if (plain != null) {
            requested.addAll(plain);
        }
        var distinct = requested.stream().distinct().toList();
        if (distinct.size() > max) {
            throw new InvalidRequestException("Validation failed: at most " + max + " IDs can be requested");
        }
        return distinct.stream().flatMap(id -> uuid(id).stream()).distinct().toList();
    }

    /**
     * Reads a flag the way Mastodon does: a missing or empty value is false, and anything not recognized as false is true.
     */
    static boolean flag(@Nullable String value) {
        return value != null && !value.isEmpty() && !FALSE_VALUES.contains(value.toLowerCase(Locale.ROOT));
    }

    /**
     * Reads a text value from a request body. An empty value counts as missing, because form clients send fields they
     * haven't filled in. A value of the wrong type is rejected rather than treated as missing.
     */
    static @Nullable String string(Map<String, ?> parameters, String name) {
        return switch (parameters.get(name)) {
            case null -> null;
            case String string -> string.isEmpty() ? null : string;
            default -> throw new InvalidRequestException("Validation failed: " + name + " must be a string");
        };
    }

    /**
     * Reads a flag from a request body, which can be a boolean or a string read as {@link #flag(String)} does. A missing
     * value is false.
     */
    static boolean flag(Map<String, ?> parameters, String name) {
        return switch (parameters.get(name)) {
            case null -> false;
            case Boolean flag -> flag;
            case String string -> flag(string);
            default -> throw new InvalidRequestException("Validation failed: " + name + " must be a boolean");
        };
    }

    /**
     * Mastodon lets {@code local} win when both it and {@code remote} are given.
     */
    static StatusOrigin origin(@Nullable String local, @Nullable String remote) {
        return flag(local) ? StatusOrigin.LOCAL : flag(remote) ? StatusOrigin.REMOTE : StatusOrigin.ANY;
    }

    /**
     * Adds the flag that {@link #origin} read, for the links to a timeline's other pages.
     */
    static void putOrigin(Map<String, ? super String> filters, StatusOrigin origin) {
        switch (origin) {
            case LOCAL -> filters.put("local", "true");
            case REMOTE -> filters.put("remote", "true");
            case ANY -> {
            }
        }
    }

    static IdPage page(
            @Nullable String limit, @Nullable String maxId, @Nullable String sinceId, @Nullable String minId) {
        return page(limit, maxId, sinceId, minId, PageLimits.STATUSES, PageLimits.MAX_STATUSES);
    }

    /**
     * For a list of accounts, even one paged by the IDs of something else, such as follows.
     */
    static IdPage accountPage(
            @Nullable String limit, @Nullable String maxId, @Nullable String sinceId, @Nullable String minId) {
        return page(limit, maxId, sinceId, minId, PageLimits.ACCOUNTS, PageLimits.MAX_ACCOUNTS);
    }

    static IdPage followedTagPage(
            @Nullable String limit, @Nullable String maxId, @Nullable String sinceId, @Nullable String minId) {
        return page(limit, maxId, sinceId, minId, PageLimits.FOLLOWED_TAGS, PageLimits.MAX_FOLLOWED_TAGS);
    }

    static IdPage domainBlockPage(
            @Nullable String limit, @Nullable String maxId, @Nullable String sinceId, @Nullable String minId) {
        return page(limit, maxId, sinceId, minId, PageLimits.DOMAIN_BLOCKS, PageLimits.MAX_DOMAIN_BLOCKS);
    }

    static IdPage domainAllowPage(
            @Nullable String limit, @Nullable String maxId, @Nullable String sinceId, @Nullable String minId) {
        return page(limit, maxId, sinceId, minId, PageLimits.DOMAIN_ALLOWS, PageLimits.MAX_DOMAIN_ALLOWS);
    }

    static IdPage ipBlockPage(
            @Nullable String limit, @Nullable String maxId, @Nullable String sinceId, @Nullable String minId) {
        return page(limit, maxId, sinceId, minId, PageLimits.IP_BLOCKS, PageLimits.MAX_IP_BLOCKS);
    }

    static IdPage emailBlockPage(
            @Nullable String limit, @Nullable String maxId, @Nullable String sinceId, @Nullable String minId) {
        return page(limit, maxId, sinceId, minId, PageLimits.EMAIL_BLOCKS, PageLimits.MAX_EMAIL_BLOCKS);
    }

    /**
     * @param byDefault the limit when none is given
     * @param max       what a larger limit is clamped to, as a smaller one is to 1
     */
    static IdPage page(
            @Nullable String limit,
            @Nullable String maxId,
            @Nullable String sinceId,
            @Nullable String minId,
            int byDefault,
            int max) {
        return new IdPage(
                Math.clamp(limit(limit, byDefault), 1, max),
                cursor("max_id", maxId),
                cursor("since_id", sinceId),
                cursor("min_id", minId));
    }

    /**
     * Like {@link #page(String, String, String, String, int, int)}, for a list whose IDs are numbers.
     */
    static NumberPage numberPage(
            @Nullable String limit,
            @Nullable String maxId,
            @Nullable String sinceId,
            @Nullable String minId,
            int byDefault,
            int max) {
        return new NumberPage(
                Math.clamp(limit(limit, byDefault), 1, max),
                numberCursor("max_id", maxId),
                numberCursor("since_id", sinceId),
                numberCursor("min_id", minId));
    }

    static ReportFilter reportFilter(boolean resolved, @Nullable String accountId, @Nullable String targetAccountId) {
        return new ReportFilter(resolved, cursor("account_id", accountId), cursor("target_account_id", targetAccountId));
    }

    static IdPage adminAccountPage(
            @Nullable String limit, @Nullable String maxId, @Nullable String sinceId, @Nullable String minId) {
        return page(limit, maxId, sinceId, minId, PageLimits.ADMIN_ACCOUNTS, PageLimits.MAX_ADMIN_ACCOUNTS);
    }

    /**
     * @return null for a missing or empty value, which Mastodon's filters ignore
     */
    static @Nullable String filter(@Nullable String value) {
        return value == null || value.isEmpty() ? null : value;
    }

    /**
     * The viewer's account. Public endpoints have no token for anonymous requests, and an app token has no account.
     */
    static Optional<UUID> viewer(@Nullable TokenPrincipal token) {
        return token == null ? Optional.empty() : token.actorId();
    }

    static Optional<UUID> relationshipViewer(@Nullable TokenPrincipal token, @Nullable String withRelationships) {
        // Relationships include private notes, so require the same scope as /accounts/relationships.
        return flag(withRelationships) && token != null && token.scopes().contains("read:follows")
                ? token.actorId() : Optional.empty();
    }

    /**
     * A page of a ranked list, which pages by how many to skip, since its items have no order of their own.
     */
    record OffsetPage(int limit, int offset) {
    }

    /**
     * Clamps the limit to 1 through {@code maxLimit}, and counts a negative offset as zero.
     */
    static OffsetPage offsetPage(@Nullable String limit, @Nullable String offset, int defaultLimit, int maxLimit) {
        return new OffsetPage(Math.clamp(number("limit", limit, defaultLimit), 1, maxLimit),
                Math.max(0, number("offset", offset, 0)));
    }

    /**
     * Reads a whole number, or returns the default if it's missing or empty.
     */
    static int number(String name, @Nullable String value, int defaultValue) {
        if (value == null || value.isEmpty()) {
            return defaultValue;
        }
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            throw new InvalidRequestException("Validation failed: " + name + " must be a number");
        }
    }

    /**
     * Reads {@code expires_in}, which is how many seconds from now something expires.
     *
     * @return when that is, or null for never, if it's missing or empty
     */
    static @Nullable Instant expiresAt(Map<String, ?> parameters) {
        long seconds;
        switch (parameters.get("expires_in")) {
            case null -> {
                return null;
            }
            case Number number when number.doubleValue() == number.longValue() -> seconds = number.longValue();
            case String string when string.isEmpty() -> {
                return null;
            }
            case String string -> {
                try {
                    seconds = Long.parseLong(string.strip());
                } catch (NumberFormatException e) {
                    throw new InvalidRequestException("Validation failed: expires_in must be a number of seconds");
                }
            }
            default -> throw new InvalidRequestException("Validation failed: expires_in must be a number of seconds");
        }
        if (seconds <= 0 || seconds > MAX_EXPIRES_IN) {
            throw new InvalidRequestException("Validation failed: expires_in must be from 1 to " + MAX_EXPIRES_IN);
        }
        return Instant.now().plusSeconds(seconds);
    }

    private static int limit(@Nullable String value, int defaultLimit) {
        return number("limit", value, defaultLimit);
    }

    /**
     * Reads a numbered ID, such as a notification's, which is a whole number from 0 up, written in plain digits. A number
     * too large for a {@code long} names nothing.
     */
    static Optional<Long> id(@Nullable String value) {
        if (value == null || value.isEmpty() || value.length() > 19 || !value.chars().allMatch(c -> c >= '0' && c <= '9')) {
            return Optional.empty();
        }
        try {
            return Optional.of(Long.parseLong(value));
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }

    private static @Nullable Long numberCursor(String name, @Nullable String value) {
        if (value == null || value.isEmpty()) {
            return null;
        }
        return id(value).orElseThrow(() -> new InvalidRequestException("Validation failed: " + name + " is not valid"));
    }

    private static @Nullable UUID cursor(String name, @Nullable String value) {
        if (value == null || value.isEmpty()) {
            return null;
        }
        return uuid(value).orElseThrow(() -> new InvalidRequestException("Validation failed: " + name + " is not valid"));
    }
}
