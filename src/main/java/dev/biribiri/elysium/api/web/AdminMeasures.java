package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.actor.AccountCounts;
import dev.biribiri.elysium.actor.ActiveAccounts;
import dev.biribiri.elysium.actor.DailyCounts;
import dev.biribiri.elysium.actor.DayRange;
import dev.biribiri.elysium.actor.ServerAccounts;
import dev.biribiri.elysium.content.StatusCounts;
import dev.biribiri.elysium.graph.ServerFollows;
import dev.biribiri.elysium.moderation.Reports;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * Answers each key of Mastodon's admin measures.
 */
@Component
class AdminMeasures {

    private final ActiveAccounts activeAccounts;
    private final AccountCounts accounts;
    private final StatusCounts statuses;
    private final ServerFollows follows;
    private final Reports reports;
    private final MetricsCache cache;

    AdminMeasures(ActiveAccounts activeAccounts, AccountCounts accounts, StatusCounts statuses, ServerFollows follows,
                  Reports reports, MetricsCache cache) {
        this.activeAccounts = activeAccounts;
        this.accounts = accounts;
        this.statuses = statuses;
        this.follows = follows;
        this.reports = reports;
        this.cache = cache;
    }

    /**
     * @return the measure, or empty if there's none with that key
     */
    Optional<AdminMeasureResponse> find(String key, MetricsParameters parameters) {
        return Optional.ofNullable(switch (key) {
            case "active_users" -> compared(key, parameters, activeAccounts::countByDay);
            case "new_users" -> compared(key, parameters, accounts::created);
            case "interactions" -> compared(key, parameters, statuses::interactions);
            case "opened_reports" -> compared(key, parameters, reports::countOpened);
            case "resolved_reports" -> compared(key, parameters, reports::countResolved);
            case "tag_accounts" -> tag(key, parameters, statuses::tagAccounts);
            case "tag_uses" -> tag(key, parameters, statuses::tagUses);
            case "tag_servers" -> tag(key, parameters, statuses::tagServers);
            case "instance_accounts" -> server(key, parameters, accounts::knownFrom);
            case "instance_media_attachments" -> {
                var server = parameters.server(key);
                var range = parameters.range();
                yield cache.measure(List.of(key, server, range), () -> AdminMeasureResponse.bytes(
                        key, statuses.attachmentBytesFromServer(server, range), range));
            }
            case "instance_reports" -> server(key, parameters, reports::countAbout);
            case "instance_statuses" -> server(key, parameters, statuses::fromServer);
            case "instance_follows" -> server(key, parameters, follows::ofServer);
            case "instance_followers" -> server(key, parameters, follows::byServer);
            default -> null;
        });
    }

    private AdminMeasureResponse compared(
            String key, MetricsParameters parameters, Function<DayRange, DailyCounts> count) {
        var range = parameters.range();
        return cache.measure(List.of(key, range), () -> AdminMeasureResponse.compared(
                key, count.apply(range), count.apply(range.previous()), range));
    }

    private AdminMeasureResponse tag(
            String key, MetricsParameters parameters, BiFunction<String, DayRange, DailyCounts> count) {
        var tag = parameters.tag(key);
        var range = parameters.range();
        return cache.measure(List.of(key, tag, range), () -> AdminMeasureResponse.compared(
                key, count.apply(tag, range), count.apply(tag, range.previous()), range));
    }

    private AdminMeasureResponse server(
            String key, MetricsParameters parameters, BiFunction<ServerAccounts, DayRange, DailyCounts> count) {
        var server = parameters.server(key);
        var range = parameters.range();
        return cache.measure(List.of(key, server, range),
                () -> AdminMeasureResponse.allTime(key, count.apply(server, range), range));
    }
}
