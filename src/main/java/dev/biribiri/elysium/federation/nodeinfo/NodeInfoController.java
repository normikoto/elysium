package dev.biribiri.elysium.federation.nodeinfo;

import dev.biribiri.elysium.federation.vocab.ActivityStreams;
import dev.biribiri.elysium.federation.webfinger.JsonResourceDescriptor;
import dev.biribiri.elysium.actor.ActiveAccounts;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.actor.InstanceBranding;
import dev.biribiri.elysium.actor.InstanceDescription;
import dev.biribiri.elysium.actor.InstanceProperties;
import dev.biribiri.elysium.actor.ProfileProperties;
import dev.biribiri.elysium.actor.ProfileService;
import dev.biribiri.elysium.actor.RegistrationProperties;
import dev.biribiri.elysium.actor.UsageProperties;
import dev.biribiri.elysium.content.AttachmentProperties;
import dev.biribiri.elysium.content.ContentType;
import dev.biribiri.elysium.content.Poll;
import dev.biribiri.elysium.content.StatusService;
import dev.biribiri.elysium.mail.Mailer;
import dev.biribiri.elysium.moderation.BubbleDomain;
import dev.biribiri.elysium.moderation.BubbleDomains;
import io.swagger.v3.oas.annotations.ExternalDocumentation;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.info.BuildProperties;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;

/**
 * NodeInfo 2.0 and 2.1, which other servers and crawlers read to learn the server's software and usage, and the
 * {@code /.well-known/nodeinfo} links that lead to them.
 */
@CrossOrigin
@RestController
@Tag(name = "NodeInfo", description = """
        Information about the server's software and usage. Any origin can read these through CORS.""",
        externalDocs = @ExternalDocumentation(url = "https://nodeinfo.diaspora.software/"))
public class NodeInfoController {

    private static final String PATH_2_0 = "/nodeinfo/2.0";
    private static final String PATH_2_1 = "/nodeinfo/2.1";
    private static final String JSON_SUFFIX = ".json";
    private static final String PATH_ACTOR = "/actor";
    private static final String SCHEMA_2_0 = "http://nodeinfo.diaspora.software/ns/schema/2.0";
    private static final String SCHEMA_2_1 = "http://nodeinfo.diaspora.software/ns/schema/2.1";
    private static final String AS_APPLICATION = ActivityStreams.CONTEXT + "#Application";
    private static final String USAGE = """
            Reports `activitypub` as the protocol. Usage includes the local user count and `localPosts`, which counts \
            replies and excludes direct statuses. Elysium omits `localComments`.

            `activeMonth` and `activeHalfyear` count the users active in the last\s""" + ActiveAccounts.MONTH_DAYS + " and "
            + ActiveAccounts.HALF_YEAR_DAYS + """
            \sdays. Counts may be up to an hour old. Elysium omits them when `elysium.usage.publish` is off.

            `metadata.features` lists Pleroma's `pleroma_emoji_reactions` and `custom_emoji_reactions` for clients \
            that check before offering reactions, `polls`, `editing`, `quote_posting`, \
            `pleroma:bookmark_folders`, and `pleroma:block_expiration`, and Akkoma's `bubble_timeline` while admins \
            have servers in the bubble timeline. `metadata.nodeName` is the name \
            admins set, or the domain, and `metadata.nodeDescription` is a plain-text excerpt of up to 200 \
            characters from the server's description, or empty.

            The rest of `metadata` is what Pleroma frontends such as akkoma-fe read at startup: `uploadLimits` in \
            bytes, `pollLimits`, `fieldsLimits`, `postFormats`, `publicTimelineVisibility`, \
            `federatedTimelineAvailable`, `federation.enabled`, which is true, \
            `accountActivationRequired`, which is true when sign-ups without an invite are open, since those confirm \
            an email address, `localBubbleInstances`, which lists the servers in the bubble timeline \
            other than this one, `suggestions`, `staffAccounts`, which is empty, and `mailerEnabled`, which says \
            whether the server can send email, such as to reset a password.""";
    private static final String JSON_PATH = """
            The same document at Pleroma's path, with a suffix, which Pleroma frontends such as akkoma-fe read.""";

    private static final URI REPOSITORY = URI.create("https://github.com/normikoto/elysium");

    private final ActorService actors;
    private final StatusService statuses;
    private final InstanceProperties instance;
    private final BuildProperties build;
    private final RegistrationProperties registration;
    private final UsageProperties usage;
    private final ActiveAccounts activeAccounts;
    private final InstanceBranding branding;
    private final InstanceDescription description;
    private final ProfileProperties profiles;
    private final AttachmentProperties attachments;
    private final BubbleDomains bubble;
    private final Mailer mailer;

    NodeInfoController(
            ActorService actors,
            StatusService statuses,
            InstanceProperties instance,
            BuildProperties build,
            RegistrationProperties registration,
            UsageProperties usage,
            ActiveAccounts activeAccounts,
            InstanceBranding branding,
            InstanceDescription description,
            ProfileProperties profiles,
            AttachmentProperties attachments,
            BubbleDomains bubble,
            Mailer mailer) {
        this.mailer = mailer;
        this.profiles = profiles;
        this.attachments = attachments;
        this.bubble = bubble;
        this.branding = branding;
        this.description = description;
        this.actors = actors;
        this.statuses = statuses;
        this.instance = instance;
        this.build = build;
        this.registration = registration;
        this.usage = usage;
        this.activeAccounts = activeAccounts;
    }

    @GetMapping(path = "/.well-known/nodeinfo", produces = {"application/jrd+json", MediaType.APPLICATION_JSON_VALUE})
    @Operation(
            operationId = "nodeInfoLinks",
            summary = "Find the NodeInfo documents",
            description = "Links to the 2.1 and 2.0 documents.",
            responses = @ApiResponse(responseCode = "200", description = "The links."))
    JsonResourceDescriptor links() {
        return JsonResourceDescriptor.ofLinks(List.of(
                new JsonResourceDescriptor.Link(SCHEMA_2_1, instance.resolve(PATH_2_1)),
                new JsonResourceDescriptor.Link(SCHEMA_2_0, instance.resolve(PATH_2_0)),
                new JsonResourceDescriptor.Link(AS_APPLICATION, instance.resolve(PATH_ACTOR))));
    }

    @GetMapping(path = PATH_2_1, produces = "application/json; profile=\"" + SCHEMA_2_1 + "#\"")
    @Operation(
            operationId = "nodeInfo21",
            summary = "Get NodeInfo 2.1",
            description = USAGE + " The same as 2.0, plus the software's repository.",
            responses = @ApiResponse(responseCode = "200", description = "The document."))
    NodeInfo nodeInfo2_1() {
        return nodeInfo("2.1", REPOSITORY);
    }

    /**
     * Pleroma's path, which akkoma-fe reads. Spring doesn't match suffixes, so it needs a mapping of its own.
     */
    @GetMapping(path = PATH_2_1 + JSON_SUFFIX, produces = "application/json; profile=\"" + SCHEMA_2_1 + "#\"")
    @Operation(
            operationId = "nodeInfo21Json",
            summary = "Get NodeInfo 2.1, at Pleroma's path",
            description = JSON_PATH,
            responses = @ApiResponse(responseCode = "200", description = "The document."))
    NodeInfo nodeInfo2_1Json() {
        return nodeInfo2_1();
    }

    /**
     * The 2.0 schema doesn't allow a repository.
     */
    @GetMapping(path = PATH_2_0, produces = "application/json; profile=\"" + SCHEMA_2_0 + "#\"")
    @Operation(
            operationId = "nodeInfo20",
            summary = "Get NodeInfo 2.0",
            description = USAGE,
            responses = @ApiResponse(responseCode = "200", description = "The document."))
    NodeInfo nodeInfo2_0() {
        return nodeInfo("2.0", null);
    }

    /**
     * Pleroma's path, which akkoma-fe reads. Spring doesn't match suffixes, so it needs a mapping of its own.
     */
    @GetMapping(path = PATH_2_0 + JSON_SUFFIX, produces = "application/json; profile=\"" + SCHEMA_2_0 + "#\"")
    @Operation(
            operationId = "nodeInfo20Json",
            summary = "Get NodeInfo 2.0, at Pleroma's path",
            description = JSON_PATH,
            responses = @ApiResponse(responseCode = "200", description = "The document."))
    NodeInfo nodeInfo2_0Json() {
        return nodeInfo2_0();
    }

    private NodeInfo nodeInfo(String version, @Nullable URI repository) {
        return new NodeInfo(
                version,
                new NodeInfo.Software("elysium",
                        Objects.requireNonNull(build.getVersion(), "The build info has the project's version"),
                        repository),
                List.of("activitypub"),
                new NodeInfo.Services(List.of(), List.of()),
                registration.acceptsUninvited(),
                new NodeInfo.Usage(users(), statuses.countLocal()),
                metadata());
    }

    /**
     * The server's name and description, by Mastodon's and Misskey's names, which crawlers and other servers list it by,
     * and then Pleroma's fields. akkoma-fe reads those at startup, and stops at the first one missing, before it learns
     * which timelines it can show, and then can't start.
     */
    private Map<String, Object> metadata() {
        var current = branding.current();
        var profileImage = profiles.maxImageSize().toBytes();
        var bubbleDomains = bubble.list().stream().map(BubbleDomain::domain).toList();
        return Map.ofEntries(
                Map.entry("features", features(bubbleDomains)),
                Map.entry("nodeName", current.name()),
                Map.entry("nodeDescription", InstanceDescription.shortText(description.get().html())),
                Map.entry("uploadLimits", Map.of(
                        "general", attachments.largest().toBytes(),
                        "avatar", profileImage,
                        "background", profileImage,
                        "banner", profileImage)),
                Map.entry("pollLimits", Map.of(
                        "max_options", Poll.MAX_OPTIONS,
                        "max_option_chars", Poll.MAX_OPTION_CHARACTERS,
                        "min_expiration", Poll.MIN_EXPIRATION,
                        "max_expiration", Poll.MAX_EXPIRATION)),
                Map.entry("fieldsLimits", Map.of(
                        "maxFields", profiles.maxFields(),
                        "nameLength", ProfileService.MAX_FIELD_NAME,
                        "valueLength", ProfileService.MAX_FIELD_VALUE)),
                Map.entry("postFormats", POST_FORMATS),
                // Anyone can read the public timelines. akkoma-fe still only shows the bubble when it has servers.
                Map.entry("publicTimelineVisibility", Map.of("local", true, "federated", true, "bubble", true)),
                Map.entry("federatedTimelineAvailable", true),
                // pleroma-fe reads this before the rest of the metadata, and treats the server as not federating
                // without it. akkoma-fe keeps whichever of this and the instance API's it reads last, so
                // api.web.InstanceController has to send the same.
                Map.entry("federation", Map.of("enabled", true)),
                // Sign-ups without an invite confirm an email address, so the sign-up form has to ask for one.
                Map.entry("accountActivationRequired", registration.acceptsUninvited()),
                Map.entry("localBubbleInstances", bubbleDomains),
                // Pleroma's suggestions come from a service of its own, which Elysium doesn't have.
                Map.entry("suggestions", Map.of("enabled", false)),
                // Elysium doesn't name its staff, as the instance API leaves out the contact account.
                Map.entry("staffAccounts", List.of()),
                // pleroma-fe only offers to reset a forgotten password when this is true.
                Map.entry("mailerEnabled", mailer.isConfigured()));
    }

    /**
     * As on Akkoma, the bubble timeline is only a feature while there are other servers in it.
     */
    private static List<String> features(List<String> bubbleDomains) {
        return bubbleDomains.isEmpty() ? FEATURES : Stream.concat(FEATURES.stream(), Stream.of(BUBBLE_FEATURE)).toList();
    }

    private NodeInfo.Users users() {
        if (!usage.publish()) {
            return new NodeInfo.Users(actors.countLocal(), null, null);
        }
        var active = activeAccounts.recentCounts();
        return new NodeInfo.Users(actors.countLocal(), active.month(), active.halfYear());
    }

    /**
     * Pleroma's names for what it supports, which clients read to decide whether to offer emoji reactions, polls,
     * editing, quotes, bookmark folders, and blocks that expire. {@code api.web.InstanceController} repeats them in
     * {@code GET /api/v1/instance}, since akkoma-fe reads both at startup and keeps whichever comes last, so a change here
     * has to be made there too.
     */
    private static final List<String> FEATURES =
            List.of("pleroma_emoji_reactions", "custom_emoji_reactions", "polls", "editing", "quote_posting",
                    "pleroma:bookmark_folders", "pleroma:block_expiration");

    private static final String BUBBLE_FEATURE = "bubble_timeline";

    private static final List<String> POST_FORMATS = Arrays.stream(ContentType.values()).map(ContentType::value).toList();
}
