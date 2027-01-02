package dev.biribiri.elysium.auth.internal;

import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.actor.EndorsementVisibility;
import dev.biribiri.elysium.actor.ImageDescriptions;
import dev.biribiri.elysium.actor.InstanceProperties;
import dev.biribiri.elysium.actor.InvalidProfileException;
import dev.biribiri.elysium.actor.Profile;
import dev.biribiri.elysium.actor.ProfileChange;
import dev.biribiri.elysium.actor.ProfileImage;
import dev.biribiri.elysium.actor.ProfileService;
import dev.biribiri.elysium.auth.RoleBadges;
import dev.biribiri.elysium.auth.Staff;
import dev.biribiri.elysium.content.MediaDisplay;
import dev.biribiri.elysium.content.OtherQuotes;
import dev.biribiri.elysium.content.PostingDefaults;
import dev.biribiri.elysium.content.QuotePolicy;
import dev.biribiri.elysium.content.ReadingPreferences;
import dev.biribiri.elysium.content.ReadingPreferences.Reading;
import dev.biribiri.elysium.content.StatusService;
import dev.biribiri.elysium.content.Visibility;
import jakarta.servlet.http.HttpServletResponse;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Stream;

/**
 * Lets someone change their own profile and account settings. Applications can change the same ones through the API, with
 * the same limits.
 */
@Controller
class SettingsController {

    private final ActorService actors;
    private final ProfileService profiles;
    private final InstanceProperties instance;
    private final Staff staff;
    private final PostingDefaults postingDefaults;
    private final ReadingPreferences readingPreferences;
    private final RoleBadges roleBadges;

    SettingsController(
            ActorService actors, ProfileService profiles, InstanceProperties instance, Staff staff,
            PostingDefaults postingDefaults, ReadingPreferences readingPreferences, RoleBadges roleBadges) {
        this.actors = actors;
        this.roleBadges = roleBadges;
        this.postingDefaults = postingDefaults;
        this.readingPreferences = readingPreferences;
        this.profiles = profiles;
        this.instance = instance;
        this.staff = staff;
    }

    /**
     * A row on the form for a field. Verification is only shown for a field as it's saved.
     */
    record FieldRow(String name, String value, boolean verified) {
    }

    /**
     * What the account's new statuses get when its app doesn't say, as the API's {@code source} has it.
     *
     * @param language a language code, or empty for none
     */
    record Posting(
            Visibility visibility, String language, boolean sensitive, QuotePolicy quotePolicy, OtherQuotes quoteOthers) {
    }

    /**
     * A choice in one of the menus.
     */
    record Choice(String value, String label) {
    }

    private static final List<Choice> VISIBILITIES = List.of(
            new Choice(Visibility.PUBLIC.value(), "Public"),
            new Choice(Visibility.UNLISTED.value(), "Unlisted"),
            new Choice(Visibility.PRIVATE.value(), "Followers only"));

    private static final List<Choice> QUOTE_POLICIES = List.of(
            new Choice(QuotePolicy.PUBLIC.value(), "Anyone"),
            new Choice(QuotePolicy.FOLLOWERS.value(), "Your followers"),
            new Choice(QuotePolicy.NOBODY.value(), "Only you"));

    private static final List<Choice> OTHER_QUOTES = List.of(
            new Choice(OtherQuotes.REJECT.value(), "Refuse them"),
            new Choice(OtherQuotes.REVIEW.value(), "Ask you to approve them"));

    /**
     * ISO 639-1's languages, by their English names, as Mastodon offers them.
     */
    private static final List<Choice> LANGUAGES = Stream.of(Locale.getISOLanguages())
            .map(code -> new Choice(code, Locale.forLanguageTag(code).getDisplayLanguage(Locale.ENGLISH)))
            .sorted(Comparator.comparing(Choice::label))
            .toList();

    private static final List<Choice> ENDORSEMENT_VISIBILITIES = List.of(
            new Choice(EndorsementVisibility.SAME_AS_FOLLOWS.value(), "Anyone, unless you hide who you follow"),
            new Choice(EndorsementVisibility.SHOW.value(), "Anyone"),
            new Choice(EndorsementVisibility.HIDE.value(), "Only you"));

    private static final List<Choice> MEDIA_DISPLAYS = List.of(
            new Choice(MediaDisplay.DEFAULT.value(), "Hide media marked as sensitive"),
            new Choice(MediaDisplay.SHOW_ALL.value(), "Always show media"),
            new Choice(MediaDisplay.HIDE_ALL.value(), "Always hide media"));

    @GetMapping(SecurityConfig.SETTINGS_PATH)
    String form(@RequestParam(required = false) @Nullable String saved, Authentication authentication, Model model) {
        var accountId = accountId(authentication);
        var profile = profiles.find(accountId);
        var rows = profile.fields().stream()
                .map(field -> new FieldRow(field.name(), field.value(), field.verifiedAt() != null))
                .toList();
        show(model, accountId, profile, profile.displayName(), profile.note(), rows, actors.hidesCollections(accountId),
                actors.endorsementVisibility(accountId),
                profile.manuallyApprovesFollowers(), profiles.approvesFollowed(accountId), profile.indexable(),
                profile.discoverable(), profile.bot(), profile.cat(), posting(accountId),
                readingPreferences.find(accountId));
        model.addAttribute("saved", saved != null);
        return "settings";
    }

    /**
     * The form is read as a whole, rather than as a list for each field's names and values, because Spring would split a
     * single value on its commas. A checkbox that isn't ticked isn't sent, so a missing value means off.
     */
    @PostMapping(SecurityConfig.SETTINGS_PATH)
    String save(
            @RequestParam MultiValueMap<String, String> form,
            @RequestParam(required = false) @Nullable MultipartFile avatar,
            @RequestParam(required = false) @Nullable MultipartFile header,
            @RequestParam(required = false) @Nullable MultipartFile background,
            Authentication authentication,
            Model model,
            HttpServletResponse response) throws IOException {
        var accountId = accountId(authentication);
        var displayName = form.getFirst("displayName");
        var note = form.getFirst("note");
        var names = form.getOrDefault("fieldName", List.of());
        var values = form.getOrDefault("fieldValue", List.of());
        var fields = ProfileChange.NewField.zip(names, values);
        var hideCollections = "true".equals(form.getFirst("hideCollections"));
        var endorsementVisibility = choice(form, "endorsementVisibility", EndorsementVisibility::fromValue)
                .orElseGet(() -> actors.endorsementVisibility(accountId));
        var manuallyApprovesFollowers = "true".equals(form.getFirst("manuallyApprovesFollowers"));
        var approvesFollowed = "true".equals(form.getFirst("approvesFollowed"));
        var indexable = "true".equals(form.getFirst("indexable"));
        var discoverable = "true".equals(form.getFirst("discoverable"));
        var bot = "true".equals(form.getFirst("bot"));
        var cat = "true".equals(form.getFirst("cat"));
        // Only those whose role allows a badge see the checkbox, so anyone else's form would turn off what they chose through
        // the API.
        var hasBadge = staff.roleOf(accountId).badge();
        var showRole = "true".equals(form.getFirst("showRole"));
        var current = posting(accountId);
        var posting = new Posting(
                choice(form, "visibility", SettingsController::defaultVisibility).orElse(current.visibility()),
                choice(form, "language", SettingsController::defaultLanguage).orElse(current.language()),
                "true".equals(form.getFirst("sensitive")),
                choice(form, "quotePolicy", QuotePolicy::fromValue).orElse(current.quotePolicy()),
                choice(form, "quoteOthers", OtherQuotes::fromValue).orElse(current.quoteOthers()));
        var reading = new Reading(
                choice(form, "expandMedia", MediaDisplay::fromValue)
                        .orElseGet(() -> readingPreferences.find(accountId).media()),
                "true".equals(form.getFirst("expandSpoilers")));
        // Only what the form has a control for is changed, as a form with no rows for fields has none to send.
        var change = ProfileChange.NONE
                .withManuallyApprovesFollowers(manuallyApprovesFollowers)
                .withApprovesFollowed(approvesFollowed)
                .withIndexable(indexable)
                .withDiscoverable(discoverable)
                .withBot(bot)
                .withCat(cat);
        if (displayName != null) {
            change = change.withDisplayName(displayName);
        }
        if (note != null) {
            change = change.withNote(note);
        }
        for (var slot : ProfileImage.Slot.values()) {
            var description = form.getFirst(slot.key() + "Description");
            if (description != null) {
                change = change.withDescription(slot, description);
            }
        }
        // Removing every row on the page leaves no names or values to send, so the page also says that it showed fields.
        if (form.containsKey("fields") || form.containsKey("fieldName") || form.containsKey("fieldValue")) {
            change = change.withFields(fields);
        }
        try {
            // Before the files are read into memory, since Spring takes files as large as a video.
            if (avatar != null) {
                profiles.checkAvatarSize(avatar.getSize());
            }
            if (header != null) {
                profiles.checkHeaderSize(header.getSize());
            }
            if (background != null) {
                profiles.checkBackgroundSize(background.getSize());
            }
            change = change
                    .withAvatar(image(avatar, form.containsKey("removeAvatar")))
                    .withHeader(image(header, form.containsKey("removeHeader")))
                    .withBackground(image(background, form.containsKey("removeBackground")));
            if (!profiles.update(accountId, change)) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND);
            }
        } catch (InvalidProfileException e) {
            response.setStatus(HttpStatus.UNPROCESSABLE_CONTENT.value());
            var rows = fields.stream().map(field -> new FieldRow(field.name(), field.value(), false)).toList();
            var saved = profiles.find(accountId);
            show(model, accountId, saved, change.displayName().orElse(saved.displayName()), change.note().orElse(saved.note()),
                    rows, hideCollections, endorsementVisibility, manuallyApprovesFollowers, approvesFollowed,
                    indexable, discoverable, bot, cat, posting, reading);
            // What was typed is shown again, rather than what's saved, so that it can be corrected.
            change.descriptions().forEach((slot, value) -> model.addAttribute(slot.key() + "Description", value));
            if (hasBadge) {
                model.addAttribute("showRole", showRole);
            }
            model.addAttribute("error", Objects.requireNonNull(e.getMessage()).replaceFirst("^Validation failed: ", ""));
            return "settings";
        }
        if (!actors.setHidesCollections(accountId, hideCollections)
                || !actors.setEndorsementVisibility(accountId, endorsementVisibility)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        if (hasBadge) {
            roleBadges.setShowsRole(accountId, showRole);
        }
        postingDefaults.setVisibility(accountId, posting.visibility());
        postingDefaults.setLanguage(accountId, posting.language());
        postingDefaults.setSensitive(accountId, posting.sensitive());
        postingDefaults.setQuotePolicy(accountId, posting.quotePolicy());
        postingDefaults.setQuoteOthers(accountId, posting.quoteOthers());
        readingPreferences.set(accountId, reading);
        return "redirect:" + SecurityConfig.SETTINGS_PATH + "?saved";
    }

    /**
     * Direct isn't offered, since it can't be a default.
     */
    private static Optional<Visibility> defaultVisibility(String value) {
        return VISIBILITIES.stream().filter(choice -> choice.value().equals(value)).findFirst()
                .map(choice -> Visibility.fromValue(choice.value()));
    }

    /**
     * Any language code is kept, rather than only those on the menu, since an app can choose one that isn't, such as
     * {@code pt-BR}, and the menu then offers it too.
     *
     * @return empty for anything else, and the empty value for none
     */
    private static Optional<String> defaultLanguage(String value) {
        return value.isEmpty() || StatusService.isLanguageCode(value) ? Optional.of(value) : Optional.empty();
    }

    /**
     * @return the menu's languages, with the account's own if it isn't among them, so saving the page doesn't change it
     */
    private static List<Choice> languages(String current) {
        if (current.isEmpty() || LANGUAGES.stream().anyMatch(choice -> choice.value().equals(current))) {
            return LANGUAGES;
        }
        var choices = new ArrayList<Choice>();
        choices.add(new Choice(current, Locale.forLanguageTag(current).getDisplayName(Locale.ENGLISH)));
        choices.addAll(LANGUAGES);
        return choices;
    }

    private Posting posting(UUID accountId) {
        return new Posting(postingDefaults.visibility(accountId), postingDefaults.language(accountId).orElse(""),
                postingDefaults.sensitive(accountId),
                postingDefaults.quotePolicy(accountId), postingDefaults.quoteOthers(accountId));
    }

    /**
     * A menu always sends one of its values, so anything else is a bad request rather than a mistake to show on the page.
     *
     * @return empty if the form has no value for it, which leaves it as it is
     */
    private static <T> Optional<T> choice(
            MultiValueMap<String, String> form, String name, Function<String, Optional<T>> parse) {
        var value = form.getFirst(name);
        if (value == null) {
            return Optional.empty();
        }
        return Optional.of(parse.apply(value).orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST)));
    }

    /**
     * The form has a row for each field the account has, including any beyond the limit, since a lower limit doesn't
     * remove fields. Blank rows fill it up to the limit for browsers without scripts, and the page's script takes them
     * away again and adds rows as they're asked for.
     */
    private void show(
            Model model,
            UUID accountId,
            Profile saved,
            String displayName,
            String note,
            List<FieldRow> fields,
            boolean hideCollections,
            EndorsementVisibility endorsementVisibility,
            boolean manuallyApprovesFollowers,
            boolean approvesFollowed,
            boolean indexable,
            boolean discoverable,
            boolean bot,
            boolean cat,
            Posting posting,
            Reading reading) {
        var rows = fields.stream().filter(row -> !row.name().isEmpty() || !row.value().isEmpty()).toList();
        var blankRows = Math.max(0, profiles.maxFields() - rows.size());
        model.addAttribute("username", actors.findLocalById(accountId).orElseThrow().username());
        model.addAttribute("displayName", displayName);
        model.addAttribute("note", note);
        model.addAttribute("fields", rows);
        model.addAttribute("blankFields", blankRows);
        model.addAttribute("maxFields", profiles.maxFields());
        model.addAttribute("avatar", saved.avatar() == null ? null : saved.avatar().url(instance, true));
        model.addAttribute("header", saved.header() == null ? null : saved.header().url(instance, true));
        model.addAttribute("background",
                saved.background() == null ? null : saved.background().url(instance, true));
        for (var slot : ProfileImage.Slot.values()) {
            var image = switch (slot) {
                case AVATAR -> saved.avatar();
                case HEADER -> saved.header();
                case BACKGROUND -> saved.background();
            };
            model.addAttribute(slot.key() + "Description", image == null || image.description() == null ? "" : image.description());
        }
        model.addAttribute("maxImageDescription", ImageDescriptions.MAX_LENGTH);
        model.addAttribute("maxDisplayName", ProfileService.MAX_DISPLAY_NAME);
        model.addAttribute("maxNote", ProfileService.MAX_NOTE);
        model.addAttribute("maxFieldName", ProfileService.MAX_FIELD_NAME);
        model.addAttribute("maxFieldValue", ProfileService.MAX_FIELD_VALUE);
        model.addAttribute("hideCollections", hideCollections);
        model.addAttribute("endorsementVisibility", endorsementVisibility.value());
        model.addAttribute("endorsementVisibilities", ENDORSEMENT_VISIBILITIES);
        model.addAttribute("manuallyApprovesFollowers", manuallyApprovesFollowers);
        model.addAttribute("approvesFollowed", approvesFollowed);
        model.addAttribute("indexable", indexable);
        model.addAttribute("discoverable", discoverable);
        model.addAttribute("directoryShown", profiles.directoryShown());
        model.addAttribute("bot", bot);
        model.addAttribute("cat", cat);
        model.addAttribute("posting", posting);
        model.addAttribute("visibilities", VISIBILITIES);
        model.addAttribute("languages", languages(posting.language()));
        model.addAttribute("quotePolicies", QUOTE_POLICIES);
        model.addAttribute("otherQuotes", OTHER_QUOTES);
        model.addAttribute("reading", reading);
        model.addAttribute("mediaDisplays", MEDIA_DISPLAYS);
        var role = staff.roleOf(accountId);
        model.addAttribute("admin", role.isStaff());
        model.addAttribute("roleBadge", role.badge() ? role.name() : null);
        model.addAttribute("showRole", roleBadges.showsRole(accountId));
    }

    /**
     * A file input left empty is sent with no content. Choosing a new image wins over ticking "remove".
     */
    private static ProfileChange.Image image(@Nullable MultipartFile file, boolean remove) throws IOException {
        if (file != null && !file.isEmpty()) {
            return ProfileChange.Image.upload(file.getBytes());
        }
        return remove ? ProfileChange.Image.REMOVE : ProfileChange.Image.KEEP;
    }

    /**
     * A logged in user's name is their actor ID: see {@link LocalAccounts#loadUserByUsername}. The account is active, or
     * {@link ActiveAccountFilter} would have logged them out.
     */
    private UUID accountId(Authentication authentication) {
        var id = UUID.fromString(authentication.getName());
        if (actors.findLocalById(id).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        return id;
    }
}
