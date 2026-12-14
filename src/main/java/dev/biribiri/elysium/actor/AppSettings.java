package dev.biribiri.elysium.actor;

import dev.biribiri.elysium.actor.internal.AppSettingsRepository;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Settings that apps keep with a local account, so that they're the same on each device. They're a JSON value for each app,
 * by a name the app chooses, and this server doesn't read them. They can have things such as muted words, so only the
 * account itself should be shown them.
 */
@Service
public class AppSettings {

    /**
     * The most that one account's settings can take up as JSON, for all of its apps together. pleroma-fe keeps a history
     * of up to 500 changes in its own, which is most of their size.
     */
    public static final int MAX_BYTES = 256 * 1024;

    /**
     * How many objects and lists deep one app's settings can be. Jackson reads and writes at most 500 levels, and a
     * response nests settings deeper than the request that sent them, so without a lower limit some could be saved that
     * the account then couldn't be shown with.
     */
    private static final int MAX_DEPTH = 100;

    private final AppSettingsRepository repository;
    private final JsonMapper json;

    AppSettings(AppSettingsRepository repository, JsonMapper json) {
        this.repository = repository;
        this.json = json;
    }

    /**
     * @return each app's settings, by its name
     */
    public Map<String, Object> find(UUID actorId) {
        return repository.find(actorId)
                .map(settings -> json.readValue(settings, new TypeReference<Map<String, Object>>() {
                }))
                .orElseGet(Map::of);
    }

    /**
     * Checks a change before anything else in the same request is saved.
     *
     * @throws InvalidAppSettingsException if {@link #update} would refuse it
     */
    public void check(UUID actorId, Map<String, @Nullable Object> changes) {
        merge(actorId, changes);
    }

    /**
     * Replaces the settings of each app that's named, or removes them if they're null, and keeps every other app's.
     *
     * @return false if there's no such local account
     * @throws InvalidAppSettingsException if the account's settings would be too large or nested too deeply, and then
     *                                     nothing is changed
     */
    @Transactional
    public boolean update(UUID actorId, Map<String, @Nullable Object> changes) {
        if (!repository.lockAccount(actorId)) {
            return false;
        }
        repository.save(actorId, merge(actorId, changes));
        return true;
    }

    void removeForActor(UUID actorId) {
        repository.delete(actorId);
    }

    private String merge(UUID actorId, Map<String, @Nullable Object> changes) {
        var merged = new LinkedHashMap<>(find(actorId));
        changes.forEach((app, settings) -> {
            if (settings == null) {
                merged.remove(app);
            } else if (isDeeperThan(MAX_DEPTH, settings)) {
                throw new InvalidAppSettingsException("App settings can be at most " + MAX_DEPTH + " levels deep");
            } else {
                merged.put(app, settings);
            }
        });
        var written = json.writeValueAsString(merged);
        if (written.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
            throw new InvalidAppSettingsException("App settings can be at most " + MAX_BYTES / 1024 + " KB in total");
        }
        return written;
    }

    private static boolean isDeeperThan(int levels, @Nullable Object value) {
        Collection<?> inner = switch (value) {
            case Map<?, ?> object -> object.values();
            case Collection<?> list -> list;
            case null, default -> null;
        };
        return inner != null && (levels == 0 || inner.stream().anyMatch(each -> isDeeperThan(levels - 1, each)));
    }
}
