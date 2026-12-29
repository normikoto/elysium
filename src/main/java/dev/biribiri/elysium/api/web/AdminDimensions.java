package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.actor.RankedCount;
import dev.biribiri.elysium.api.web.AdminDimensionResponse.Item;
import dev.biribiri.elysium.auth.SignUpSources;
import dev.biribiri.elysium.content.StatusCounts;
import dev.biribiri.elysium.graph.ServerFollows;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Answers each key of Mastodon's admin dimensions.
 */
@Component
class AdminDimensions {

    private final StatusCounts statuses;
    private final ServerFollows follows;
    private final SignUpSources signUps;
    private final ServerSoftware software;
    private final MetricsCache cache;

    AdminDimensions(StatusCounts statuses, ServerFollows follows, SignUpSources signUps, ServerSoftware software,
                    MetricsCache cache) {
        this.statuses = statuses;
        this.follows = follows;
        this.signUps = signUps;
        this.software = software;
        this.cache = cache;
    }

    /**
     * @return the dimension, or empty if there's none with that key
     */
    Optional<AdminDimensionResponse> find(String key, MetricsParameters parameters) {
        return Optional.ofNullable(switch (key) {
            case "languages" -> {
                var range = parameters.range();
                var limit = parameters.limit();
                yield get(List.of(key, range, limit),
                        () -> languages(statuses.activeAccountsByLanguage(range, limit)));
            }
            case "sources" -> {
                var range = parameters.range();
                var limit = parameters.limit();
                yield get(List.of(key, range, limit), () -> signUps.count(range, limit).stream()
                        .map(AdminDimensions::source)
                        .toList());
            }
            case "servers" -> {
                var range = parameters.range();
                var limit = parameters.limit();
                yield get(List.of(key, range, limit), () -> named(statuses.byServer(range, limit)));
            }
            case "space_usage" -> get(List.of(key), () -> List.of(
                    Item.bytes("postgresql", "PostgreSQL", software.databaseBytes()),
                    Item.bytes("media", "Media storage", statuses.mediaBytes())));
            case "software_versions" -> get(List.of(key), () -> List.of(
                    Item.version("elysium", "Elysium", software.version()),
                    Item.version("java", "Java", software.javaVersion()),
                    Item.version("postgresql", "PostgreSQL", software.databaseVersion())));
            case "tag_servers" -> {
                var tag = parameters.tag(key);
                var range = parameters.range();
                var limit = parameters.limit();
                yield get(List.of(key, tag, range, limit), () -> named(statuses.tagUsesByServer(tag, range, limit)));
            }
            case "tag_languages" -> {
                var tag = parameters.tag(key);
                var range = parameters.range();
                var limit = parameters.limit();
                yield get(List.of(key, tag, range, limit), () -> languages(statuses.tagUsesByLanguage(tag, range, limit)));
            }
            case "instance_accounts" -> {
                var server = parameters.server(key);
                var limit = parameters.limit();
                yield get(List.of(key, server, limit), () -> named(follows.mostFollowed(server, limit)));
            }
            case "instance_languages" -> {
                var server = parameters.server(key);
                var range = parameters.range();
                var limit = parameters.limit();
                yield get(List.of(key, server, range, limit),
                        () -> languages(statuses.fromServerByLanguage(server, range, limit)));
            }
            default -> null;
        });
    }

    /**
     * @param request the key, and everything else that the data depends on
     */
    private AdminDimensionResponse get(List<Object> request, Supplier<List<Item>> data) {
        return cache.dimension(request, () -> new AdminDimensionResponse((String) request.getFirst(), data.get()));
    }

    private static Item source(SignUpSources.Source source) {
        var application = source.application();
        return application == null
                ? Item.count("web", "Website", source.accounts())
                : Item.count(application, application, source.accounts());
    }

    private static List<Item> named(List<RankedCount> counts) {
        return items(counts, Function.identity());
    }

    private static List<Item> languages(List<RankedCount> counts) {
        return items(counts, language -> language.equals(StatusCounts.NO_LANGUAGE)
                ? "None" : Locale.forLanguageTag(language).getDisplayName(Locale.ENGLISH));
    }

    private static List<Item> items(List<RankedCount> counts, Function<String, String> humanKey) {
        return counts.stream()
                .map(counted -> Item.count(counted.key(), humanKey.apply(counted.key()), counted.count()))
                .toList();
    }
}
