package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.actor.Actor;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.actor.AppSettings;
import dev.biribiri.elysium.actor.InstanceProperties;
import dev.biribiri.elysium.actor.Profile;
import dev.biribiri.elysium.actor.ProfileService;
import dev.biribiri.elysium.auth.RoleBadges;
import dev.biribiri.elysium.auth.Staff;
import dev.biribiri.elysium.content.CustomEmojis;
import dev.biribiri.elysium.content.PostingDefaults;
import dev.biribiri.elysium.content.StatusService;
import dev.biribiri.elysium.graph.FollowService;
import dev.biribiri.elysium.graph.Relationship;
import dev.biribiri.elysium.moderation.DomainBlocks;
import dev.biribiri.elysium.notification.NotificationService;
import dev.biribiri.elysium.push.PushSettings;
import dev.biribiri.elysium.text.Shortcodes;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Builds account responses, loading what they count for all of the accounts together rather than one query each.
 */
@Component
class AccountResponses {

    private final ActorService actors;
    private final StatusService statuses;
    private final FollowService follows;
    private final InstanceProperties instance;
    private final ProfileService profiles;
    private final PostingDefaults postingDefaults;
    private final CustomEmojis emojis;
    private final DomainBlocks domainBlocks;
    private final AppSettings appSettings;
    private final RoleBadges roleBadges;
    private final Staff staff;
    private final NotificationService notifications;
    private final PushSettings pushSettings;

    AccountResponses(
            ActorService actors,
            StatusService statuses,
            FollowService follows,
            InstanceProperties instance,
            ProfileService profiles,
            PostingDefaults postingDefaults,
            CustomEmojis emojis,
            DomainBlocks domainBlocks,
            AppSettings appSettings,
            RoleBadges roleBadges,
            Staff staff,
            NotificationService notifications,
            PushSettings pushSettings) {
        this.notifications = notifications;
        this.pushSettings = pushSettings;
        this.roleBadges = roleBadges;
        this.staff = staff;
        this.appSettings = appSettings;
        this.domainBlocks = domainBlocks;
        this.postingDefaults = postingDefaults;
        this.emojis = emojis;
        this.actors = actors;
        this.profiles = profiles;
        this.statuses = statuses;
        this.follows = follows;
        this.instance = instance;
    }

    AccountResponse one(Actor actor) {
        return Objects.requireNonNull(byId(List.of(actor)).get(actor.id()));
    }

    /**
     * The account as its owner sees it, which is only ever a local one.
     */
    CredentialAccountResponse credential(Actor actor) {
        return credential(actor, appSettings.find(actor.id()));
    }

    /**
     * @param settings null for a token without permission to read app settings
     */
    CredentialAccountResponse credential(Actor actor, @Nullable Map<String, Object> settings) {
        var profile = profiles.find(actor.id());
        var account = Objects.requireNonNull(byId(List.of(actor), Map.of(actor.id(), profile), true, Map.of()).get(actor.id()));
        return CredentialAccountResponse.from(
                account.asOwn(settings, staff.roleOf(actor.id()), new AccountResponse.NotificationSettings(
                        notifications.policy(actor.id()).blocksStrangers(), pushSettings.hidesContents(actor.id()))),
                profile,
                roleBadges.showsRole(actor.id()), follows.countRequests(actor.id()),
                postingDefaults.quotePolicy(actor.id()), postingDefaults.quoteOthers(actor.id()),
                postingDefaults.sensitive(actor.id()), postingDefaults.visibility(actor.id()),
                postingDefaults.language(actor.id()));
    }

    /**
     * @return a response for each account, in the same order
     */
    List<AccountResponse> build(List<Actor> found) {
        return build(found, Optional.empty());
    }

    List<AccountResponse> build(List<Actor> found, Optional<UUID> relationshipViewer) {
        var ids = found.stream().map(Actor::id).toList();
        var relationships = relationshipViewer.filter(_ -> !ids.isEmpty())
                .map(viewer -> follows.relationships(viewer, ids).stream()
                        .collect(Collectors.toMap(Relationship::otherId, RelationshipResponse::from, (a, b) -> a)))
                .orElse(Map.of());
        var responses = byId(found, profiles.findAll(ids), true, relationships);
        return found.stream().map(actor -> Objects.requireNonNull(responses.get(actor.id()))).toList();
    }

    /**
     * @return a response for each account, by its ID
     */
    Map<UUID, AccountResponse> byId(Collection<Actor> found) {
        return byId(found, profiles.findAll(found.stream().map(Actor::id).toList()), true, Map.of());
    }

    /**
     * @param withMoved whether to include the accounts these have moved to, which aren't included in those
     */
    private Map<UUID, AccountResponse> byId(
            Collection<Actor> found, Map<UUID, Profile> profilesById, boolean withMoved,
            Map<UUID, RelationshipResponse> relationships) {
        var ids = found.stream().map(Actor::id).toList();
        var stats = statuses.statsFor(ids);
        var counts = follows.countsFor(ids);
        var hiding = actors.hidingCollections(ids);
        var limited = actors.limitedAmong(ids);
        var named = new HashMap<UUID, Set<String>>();
        profilesById.forEach((id, profile) -> named.put(id, Shortcodes.names(profile.texts())));
        var localIds = found.stream().filter(actors::isLocal).map(Actor::id).collect(Collectors.toSet());
        var localEmojis = emojis.findLocal(named.entrySet().stream()
                .filter(entry -> localIds.contains(entry.getKey()))
                .flatMap(entry -> entry.getValue().stream())
                .collect(Collectors.toSet()));
        var shownRoles = roleBadges.shownAmong(localIds);
        var remoteEmojis = emojis.findForRemoteProfiles(
                ids.stream().filter(id -> !localIds.contains(id)).toList());
        var responses = new HashMap<UUID, AccountResponse>();
        for (var actor : found) {
            var local = localIds.contains(actor.id());
            var shortcodes = named.getOrDefault(actor.id(), Set.of());
            // Only those the profile names, as Mastodon shows them, since an actor document can list any.
            var accountEmojis = (local
                    ? shortcodes.stream().map(localEmojis::get).filter(Objects::nonNull)
                    : remoteEmojis.getOrDefault(actor.id(), List.of()).stream()
                            .filter(emoji -> shortcodes.contains(emoji.shortcode())))
                    .map(emoji -> CustomEmojiResponse.of(emoji, instance))
                    .toList();
            responses.put(actor.id(), AccountResponse.from(
                    actor,
                    local,
                    local ? actor.username() : actor.address(),
                    profilesById.getOrDefault(actor.id(), Profile.EMPTY),
                    Objects.requireNonNull(stats.get(actor.id())),
                    Objects.requireNonNull(counts.get(actor.id())),
                    local ? hiding.contains(actor.id()) : null,
                    accountEmojis,
                    limited.contains(actor.id()),
                    shownRoles.get(actor.id()),
                    relationships.get(actor.id()),
                    instance));
        }
        if (withMoved) {
            addMoved(responses, profilesById);
        }
        return responses;
    }

    private void addMoved(Map<UUID, AccountResponse> responses, Map<UUID, Profile> profilesById) {
        var movedTo = new HashMap<UUID, URI>();
        profilesById.forEach((id, profile) -> {
            if (profile.movedTo() != null && responses.containsKey(id)) {
                movedTo.put(id, profile.movedTo());
            }
        });
        if (movedTo.isEmpty()) {
            return;
        }
        var active = actors.findByUris(movedTo.values()).stream().filter(Actor::isActive).toList();
        var blocked = domainBlocks.blockedAmong(active.stream().filter(target -> !actors.isLocal(target)).toList());
        var targets = active.stream().filter(target -> !blocked.contains(target.id())).toList();
        var targetResponses = byId(targets, profiles.findAll(targets.stream().map(Actor::id).toList()), false, Map.of());
        var byUri = targets.stream().collect(Collectors.toMap(Actor::uri, target -> targetResponses.get(target.id())));
        movedTo.forEach((id, uri) -> {
            var target = byUri.get(uri);
            if (target != null) {
                responses.put(id, Objects.requireNonNull(responses.get(id)).withMoved(target));
            }
        });
    }
}
