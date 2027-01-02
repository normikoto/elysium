package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.actor.ActiveAccounts;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.actor.InstanceBackground;
import dev.biribiri.elysium.actor.InstanceBranding;
import dev.biribiri.elysium.actor.InstanceDescription;
import dev.biribiri.elysium.actor.InstanceProperties;
import dev.biribiri.elysium.actor.ProfileService;
import dev.biribiri.elysium.actor.RegistrationProperties;
import dev.biribiri.elysium.actor.UsageProperties;
import dev.biribiri.elysium.content.AttachmentProperties;
import dev.biribiri.elysium.content.ContentType;
import dev.biribiri.elysium.content.FeaturedTags;
import dev.biribiri.elysium.content.MediaAttachments;
import dev.biribiri.elysium.content.Poll;
import dev.biribiri.elysium.content.StatusPinService;
import dev.biribiri.elysium.content.StatusProperties;
import dev.biribiri.elysium.content.StatusService;
import dev.biribiri.elysium.moderation.BubbleDomains;
import dev.biribiri.elysium.moderation.DomainBlocks;
import dev.biribiri.elysium.moderation.Rules;
import dev.biribiri.elysium.push.PushSubscriptions;
import dev.biribiri.elysium.translation.Translator;
import io.swagger.v3.oas.annotations.ExternalDocumentation;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Mastodon's API for information about the server, which clients also read to decide which features to use.
 */
@RestController
@RequestMapping("/api")
@Tag(name = "Instance", description = "Information about the server.",
        externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "instance/"))
public class InstanceController {

    static final String DOMAIN_BLOCKS_OPERATION = "getInstanceDomainBlocks";

    private static final List<String> CONTENT_TYPES = Arrays.stream(ContentType.values()).map(ContentType::value).toList();

    /**
     * Clients parse this to detect features, so it has to start with a Mastodon version number.
     */
    private static final String VERSION = "4.3.0 (compatible; Elysium)";

    /**
     * The same as NodeInfo's {@code metadata.features}, which pleroma-fe and akkoma-fe read from either, apart from
     * {@link #BUBBLE_FEATURE}.
     */
    private static final List<String> PLEROMA_FEATURES =
            List.of("pleroma_emoji_reactions", "custom_emoji_reactions", "polls", "editing", "quote_posting",
                    "pleroma:bookmark_folders", "pleroma:block_expiration");

    /**
     * Only listed while there are servers in the bubble, as on Akkoma and in NodeInfo.
     */
    private static final String BUBBLE_FEATURE = "bubble_timeline";

    private static final int VIDEO_FRAME_RATE_LIMIT = 120;

    /**
     * 3840 × 2160.
     */
    private static final long VIDEO_MATRIX_LIMIT = 8_294_400;

    private final InstanceProperties instance;
    private final StatusProperties statusProperties;
    private final ActorService actors;
    private final StatusService statuses;
    private final RegistrationProperties registration;
    private final ProfileService profiles;
    private final AttachmentProperties attachments;
    private final Rules rules;
    private final UsageProperties usage;
    private final ActiveAccounts activeAccounts;
    private final WeeklyCounts weeklyCounts;
    private final PushSubscriptions push;
    private final InstanceBackground background;
    private final InstanceBranding branding;
    private final InstanceDescription description;
    private final boolean publishPeers;
    private final DomainBlocks domainBlocks;
    private final BubbleDomains bubble;
    private final boolean publishDomainBlocks;
    private final List<String> languages;
    private final Translator translator;

    InstanceController(
            InstanceProperties instance,
            StatusProperties statusProperties,
            ActorService actors,
            StatusService statuses,
            RegistrationProperties registration,
            ProfileService profiles,
            AttachmentProperties attachments,
            Rules rules,
            UsageProperties usage,
            ActiveAccounts activeAccounts,
            WeeklyCounts weeklyCounts,
            PushSubscriptions push,
            InstanceBackground background,
            InstanceBranding branding,
            InstanceDescription description,
            DomainBlocks domainBlocks,
            BubbleDomains bubble,
            Translator translator,
            @Value("${elysium.peers.publish:true}") boolean publishPeers,
            @Value("${elysium.domain-blocks.publish:false}") boolean publishDomainBlocks,
            @Value("${elysium.instance.languages:en}") List<String> languages) {
        this.languages = languages(languages);
        this.translator = translator;
        this.domainBlocks = domainBlocks;
        this.bubble = bubble;
        this.publishDomainBlocks = publishDomainBlocks;
        this.publishPeers = publishPeers;
        this.background = background;
        this.branding = branding;
        this.description = description;
        this.push = push;
        this.usage = usage;
        this.activeAccounts = activeAccounts;
        this.weeklyCounts = weeklyCounts;
        this.attachments = attachments;
        this.rules = rules;
        this.profiles = profiles;
        this.instance = instance;
        this.statusProperties = statusProperties;
        this.actors = actors;
        this.statuses = statuses;
        this.registration = registration;
    }

    @GetMapping("/v1/instance")
    @Operation(
            operationId = "getInstanceV1",
            summary = "View information about the server",
            description = """
                    Differences from Mastodon: the status length limit is in `max_toot_chars` and \
                    `configuration.statuses.max_characters`, and defaults to\s""" + StatusProperties.DEFAULT_MAX_CHARACTERS
                    + """
                     rather than 500. `version` is a Mastodon version followed by `(compatible; Elysium)`, for \
                    clients that check it to decide what to use. `configuration.accounts.max_profile_fields` says how many fields a \
                    profile can have, which Mastodon doesn't send. `background_image` is Pleroma's: the server's \
                    background, which admins set on the `/admin/background` page, or null. `stats.domain_count` counts \
                    the domains `GET /api/v1/instance/peers` lists, even if `elysium.peers.publish` is off.

                    `title` is the server's name or its domain. `short_description` is a plain-text excerpt of up to \
                    200 characters from the description admins set at `/admin/branding`, or empty. `thumbnail` is a \
                    1200 × 630 WebP image, or null.

                    `description` contains the full description as HTML, and is empty when no description is set.

                    `languages` is the `elysium.instance.languages` setting, `en` by default.

                    `pleroma` is Pleroma's, for pleroma-fe and akkoma-fe, which skip the rest of the response without \
                    it. It has `vapid_public_key`, the same key as in `GET /api/v2/instance`, and `stats.mau`, the same \
                    count as `usage.users.active_month` there. `metadata` has `account_activation_required`, which is \
                    true when sign-ups without an invite are open, since those confirm an email address, and the same \
                    `features` as NodeInfo. `metadata.federation` only has `enabled`, which is true. \
                    `metadata.fields_limits` and `metadata.post_formats` are the limits and formats in \
                    `configuration`.""",
            externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "instance/#v1"),
            responses = @ApiResponse(responseCode = "200", description = "Information about the server."))
    public InstanceResponse instance() {
        var maxCharacters = statusProperties.maxCharacters();
        var descriptionHtml = description.get().html();
        var current = branding.current();
        var thumbnail = current.thumbnailUrl();
        return new InstanceResponse(
                instance.accountDomain(),
                current.name(),
                InstanceDescription.shortText(descriptionHtml),
                descriptionHtml,
                "",
                VERSION,
                new InstanceResponse.Urls(instance.baseUrl().toString().replaceFirst("^http", "ws")),
                new InstanceResponse.Stats(actors.countLocal(), statuses.countLocal(), actors.countPeerDomains()),
                thumbnail == null ? null : thumbnail.toString(),
                languages,
                registration.acceptsUninvited(),
                registration.approvalRequired(),
                // Mastodon means whether users can make invites, which only admins can, from the command line.
                false,
                maxCharacters,
                new InstanceResponse.Configuration(
                        new InstanceResponse.Accounts(FeaturedTags.MAX_PER_ACCOUNT, StatusPinService.MAX_PER_ACCOUNT, profiles.maxFields()),
                        new InstanceResponse.Statuses(
                                maxCharacters, MediaAttachments.MAX_PER_STATUS, statuses.charactersReservedPerUrl(),
                                CONTENT_TYPES),
                        mediaAttachments(),
                        new InstanceResponse.Polls(Poll.MAX_OPTIONS, Poll.MAX_OPTION_CHARACTERS, Poll.MIN_EXPIRATION,
                                Poll.MAX_EXPIRATION)),
                null,
                rules(),
                background.url().map(Object::toString).orElse(null),
                new InstanceResponse.Pleroma(
                        new InstanceResponse.PleromaMetadata(
                                registration.acceptsUninvited(),
                                pleromaFeatures(),
                                // The same as NodeInfo's. akkoma-fe reads both at once, and keeps whichever comes last,
                                // so they have to agree.
                                new InstanceResponse.Federation(true),
                                new InstanceResponse.FieldsLimits(
                                        profiles.maxFields(), ProfileService.MAX_FIELD_NAME, ProfileService.MAX_FIELD_VALUE),
                                CONTENT_TYPES),
                        new InstanceResponse.PleromaStats(activeMonth()),
                        push.serverKey()));
    }

    @GetMapping("/v1/instance/peers")
    @Operation(
            operationId = "getInstancePeers",
            summary = "List known peer domains",
            description = """
                    Lists the domains of known remote accounts in alphabetical order. Suspended servers, and domains \
                    known only from suspended or deleted accounts, are excluded. Servers with blocks that only limit \
                    them can still appear. If `elysium.peers.publish` is off, this endpoint returns 404.""",
            externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "instance/#peers"),
            responses = {
                    @ApiResponse(responseCode = "200", description = "Known peer domains."),
                    @ApiResponse(responseCode = "404", description = "The server doesn't publish these.")})
    public List<String> peers() {
        if (!publishPeers) {
            throw new RecordNotFoundException();
        }
        return actors.peerDomains();
    }

    @GetMapping("/v1/instance/domain_blocks")
    @Operation(
            operationId = DOMAIN_BLOCKS_OPERATION,
            summary = "List suspended and limited domains",
            description = """
                    Lists suspended and limited domains in alphabetical order when `elysium.domain-blocks.publish` is \
                    enabled. The list is public and contains full domain names and their SHA-256 digests. `severity` \
                    is `suspend` or `silence`, and `comment` is always null. Blocks that only reject media aren't \
                    listed.""",
            externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "instance/#domain_blocks"),
            responses = {
                    @ApiResponse(responseCode = "200", description = "Suspended and limited domains."),
                    @ApiResponse(responseCode = "404", description = "Publishing is disabled. The response body is empty.")})
    public ResponseEntity<List<InstanceDomainBlockResponse>> domainBlocks() {
        if (!publishDomainBlocks) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(domainBlocks.suspendedOrLimited().stream().map(InstanceDomainBlockResponse::from).toList());
    }

    @GetMapping("/v1/instance/rules")
    @Operation(
            operationId = "getInstanceRules",
            summary = "View the server's rules",
            description = """
                    Differences from Mastodon: IDs are UUIDs rather than numbers, and rules have no `translations`. \
                    Admins set them on the `/admin/rules` page.""",
            externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "instance/#rules"),
            responses = @ApiResponse(responseCode = "200", description = "The rules, in order."))
    public List<RuleResponse> rules() {
        return rules.list().stream().map(RuleResponse::from).toList();
    }

    @GetMapping("/v1/instance/extended_description")
    @Operation(
            operationId = "getInstanceExtendedDescription",
            summary = "View the server's extended description",
            description = """
                    Admins set the description on the `/admin/branding` page. `content` is Markdown rendered as HTML, \
                    with raw HTML escaped. It is empty when no description is set. `updated_at` records the latest change, \
                    or the time the description was initialized if it has never changed.""",
            externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "instance/#extended-description"),
            responses = @ApiResponse(responseCode = "200", description = "The server's extended description."))
    public ExtendedDescriptionResponse extendedDescription() {
        var saved = description.get();
        return new ExtendedDescriptionResponse(ApiTimestamps.format(saved.updatedAt()), saved.html());
    }

    @GetMapping("/v1/instance/translation_languages")
    @Operation(
            operationId = "getInstanceTranslationLanguages",
            summary = "View the languages that statuses can be translated into",
            description = """
                    Lists the languages that the server's translation service translates each language into. `und` is \
                    for statuses with no `language`. Empty if the admin hasn't set a service up. The languages that \
                    authors write a status in themselves are in its `translation_languages` instead.""",
            externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "instance/#translation_languages"),
            responses = {
                    @ApiResponse(responseCode = "200", description = "Target languages by source language."),
                    @ApiResponse(responseCode = "503", description = "The translation service isn't available.")})
    public Map<String, List<String>> translationLanguages() {
        return translator.languages();
    }

    @GetMapping("/v1/instance/activity")
    @Operation(
            operationId = "getInstanceActivity",
            summary = "View weekly counts of statuses, logins, and sign-ups",
            description = """
                    The last\s""" + WeeklyCounts.WEEKS + """
                    \sweeks, newest week first, starting at midnight UTC on Monday. Counts may be up to an hour old. \
                    If `elysium.usage.publish` is off, this endpoint returns 404.

                    `statuses` counts existing statuses, excluding direct statuses, boosts, and suspended accounts' \
                    statuses. `registrations` excludes deleted accounts. `logins` counts accounts active through the \
                    API or a login session that week.""",
            externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "instance/#activity"),
            responses = {
                    @ApiResponse(responseCode = "200", description = "A week's counts each, this week first."),
                    @ApiResponse(responseCode = "404", description = "The server doesn't publish these.")})
    public List<WeeklyCountsResponse> weeks() {
        if (!usage.publish()) {
            throw new RecordNotFoundException();
        }
        return weeklyCounts.lastTwelveWeeks();
    }

    /**
     * Mastodon's API version 7 is the one with quotes, which clients only offer once this says so.
     */
    static final int MASTODON_API_VERSION = 7;

    @GetMapping("/v2/instance")
    @Operation(
            operationId = "getInstanceV2",
            summary = "View information about the server",
            description = """
                    Differences from Mastodon: the status length limit is in `configuration.statuses.max_characters`, \
                    and defaults to\s""" + StatusProperties.DEFAULT_MAX_CHARACTERS + """
                    \srather than 500. `api_versions.mastodon` is\s""" + MASTODON_API_VERSION + """
                    , which is when Mastodon added quotes, though some of what Mastodon added in the versions before it \
                    isn't here, as `docs/api.md` lists. Elysium omits the contact account.

                    `title` is the server's name or its domain. `description` is a plain-text \
                    excerpt of up to\s""" + InstanceDescription.MAX_SHORT_LENGTH + """
                    \scharacters of the description set at `/admin/branding`, or empty. The thumbnail has only \
                    `@1x`, at 1200 × 630, and no blurhash. `thumbnail.description` is its alt text or an empty string. \
                    `icon` has one 512 × 512 WebP image, or is empty.

                    `usage.users.active_month` counts the local accounts active in the last\s"""
                    + ActiveAccounts.MONTH_DAYS + """
                    \sdays. The count may be up to an hour old. It counts all local accounts if \
                    `elysium.usage.publish` is off.

                    `languages` is the `elysium.instance.languages` setting, `en` by default. \
                    `configuration.urls.status` is the `elysium.instance.status-page-url` setting, or null if it's \
                    unset. `configuration.urls` has only that and `streaming`.""",
            externalDocs = @ExternalDocumentation(url = ApiDocs.MASTODON_DOCS + "instance/#v2"),
            responses = @ApiResponse(responseCode = "200", description = "Information about the server."))
    public InstanceV2Response instanceV2() {
        var maxCharacters = statusProperties.maxCharacters();
        var current = branding.current();
        var thumbnail = current.thumbnailUrl();
        var icon = current.iconUrl();
        return new InstanceV2Response(
                instance.accountDomain(),
                current.name(),
                VERSION,
                "https://github.com/normikoto/elysium",
                InstanceDescription.shortText(description.get().html()),
                new InstanceV2Response.Usage(new InstanceV2Response.Users(activeMonth())),
                thumbnail == null ? null : InstanceV2Response.Thumbnail.of(
                        thumbnail.toString(), current.thumbnailDescription()),
                icon == null ? List.of() : List.of(new InstanceV2Response.Icon(
                        icon.toString(), InstanceBranding.ICON_SIZE)),
                languages,
                new InstanceV2Response.Configuration(
                        new InstanceV2Response.Urls(
                                instance.baseUrl().toString().replaceFirst("^http", "ws"),
                                instance.statusPageUrl()),
                        new InstanceResponse.Accounts(FeaturedTags.MAX_PER_ACCOUNT, StatusPinService.MAX_PER_ACCOUNT, profiles.maxFields()),
                        new InstanceResponse.Statuses(
                                maxCharacters, MediaAttachments.MAX_PER_STATUS, statuses.charactersReservedPerUrl(),
                                CONTENT_TYPES),
                        mediaAttachments(),
                        new InstanceResponse.Polls(Poll.MAX_OPTIONS, Poll.MAX_OPTION_CHARACTERS, Poll.MIN_EXPIRATION,
                                Poll.MAX_EXPIRATION),
                        // Clients only offer to translate when this is on. It's on without a provider too, since authors
                        // can write statuses in other languages themselves.
                        Map.of("enabled", true),
                        new InstanceV2Response.Vapid(push.serverKey())),
                new InstanceV2Response.Registrations(
                        registration.acceptsUninvited(), registration.approvalRequired(), null),
                Map.of("mastodon", MASTODON_API_VERSION),
                new InstanceV2Response.Contact("", null),
                rules());
    }

    private List<String> pleromaFeatures() {
        return bubble.list().isEmpty()
                ? PLEROMA_FEATURES : Stream.concat(PLEROMA_FEATURES.stream(), Stream.of(BUBBLE_FEATURE)).toList();
    }

    /**
     * akkoma-fe sets its interface language to the first one, unless the browser asks for another one listed, so the
     * list can't be empty.
     */
    static List<String> languages(List<String> configured) {
        var languages = configured.stream().map(String::strip).filter(language -> !language.isEmpty()).toList();
        return languages.isEmpty() ? List.of("en") : languages;
    }

    /**
     * Mastodon's entity has no way to leave this out, so when the active count isn't published it's every account, as it
     * was before use was recorded.
     */
    private long activeMonth() {
        return usage.publish() ? activeAccounts.recentCounts().month() : actors.countLocal();
    }

    /**
     * Mastodon has one limit for video and audio, so it's the larger of them. Video isn't decoded, so its frame rate and
     * size aren't limited, and these are what clients are told to keep within.
     */
    private InstanceResponse.MediaAttachments mediaAttachments() {
        return new InstanceResponse.MediaAttachments(
                MediaAttachments.SUPPORTED_TYPES,
                attachments.maxImageSize().toBytes(),
                MediaAttachments.MAX_IMAGE_PIXELS,
                Math.max(attachments.maxVideoSize().toBytes(), attachments.maxAudioSize().toBytes()),
                VIDEO_FRAME_RATE_LIMIT,
                VIDEO_MATRIX_LIMIT);
    }
}
