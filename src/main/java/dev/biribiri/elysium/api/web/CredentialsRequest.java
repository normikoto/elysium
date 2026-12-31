package dev.biribiri.elysium.api.web;

import dev.biribiri.elysium.actor.ProfileChange;
import dev.biribiri.elysium.actor.ProfileImage;
import dev.biribiri.elysium.content.OtherQuotes;
import dev.biribiri.elysium.content.QuotePolicy;
import dev.biribiri.elysium.content.StatusService;
import dev.biribiri.elysium.content.Visibility;
import org.jspecify.annotations.Nullable;
import org.springframework.util.MultiValueMap;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * Reads a request to {@code update_credentials}, from a form or JSON, into what it changes.
 *
 * <p>Clients send every setting on their edit screen whenever someone saves their profile, including ones this server
 * doesn't have. Those are accepted when they ask for what the server already does, and refused otherwise, rather than
 * ignored, so that a client doesn't tell someone a setting was saved. An empty value counts as missing for them, because
 * form clients send fields they haven't filled in. For {@code display_name} and {@code note}, an empty value clears them,
 * as on Mastodon, and for {@code pleroma_background_image}, an empty value instead of a file removes it, as on Pleroma.
 * An empty description, such as {@code avatar_description}, removes it too.
 * An empty {@code source[language]} removes the default language, as on Mastodon, which is also what {@code source}
 * returns when there's none.
 *
 * <p>Pleroma's clients send its settings too. {@code hide_follows} and {@code hide_followers} both change
 * {@code hide_collections}, since an account hides both lists or neither, {@code actor_type} changes {@code bot}, and
 * {@code show_role} whether the user's role is shown on their profile. Those that say what Elysium always does, such as {@code hide_favorites}, are only accepted with that value. So is
 * {@code language}, the language of emails, which are only in English.
 *
 * @param hideCollections null to leave it as it is
 * @param showRole           whether to show the user's role on their profile, or null to leave it as it is
 * @param quotePolicy        the default for new statuses, or null to leave it as it is
 * @param quoteOthers        what happens to the quotes of new statuses that aren't approved automatically, or null to
 *                           leave it as it is
 * @param sensitive          whether the media in new statuses is always marked sensitive, or null to leave it as it is
 * @param privacy            the visibility of new statuses and boosts when the client doesn't say, never
 *                           {@link Visibility#DIRECT}, or null to leave it as it is
 * @param language           the language code of new statuses when the client doesn't say, empty to remove it, or null
 *                           to leave it as it is
 * @param appSettings        what to change in Pleroma's settings store, by app, with null to remove an app's. Empty to
 *                           leave it as it is
 */
record CredentialsRequest(ProfileChange profile, @Nullable Boolean hideCollections, @Nullable Boolean showRole,
                          @Nullable QuotePolicy quotePolicy,
                          @Nullable OtherQuotes quoteOthers, @Nullable Boolean sensitive, @Nullable Visibility privacy,
                          @Nullable String language, Map<String, @Nullable Object> appSettings) {

    /**
     * @param hideCollections null to leave it as it is. It's read here too, since {@code source} returns it, and a
     *                        client that sends it back in {@code source} shouldn't be refused
     * @param discoverable    null to leave it as it is, and read here for the same reason
     * @param indexable       null to leave it as it is, and read here for the same reason
     */
    private record Source(
            @Nullable QuotePolicy quotePolicy, @Nullable OtherQuotes quoteOthers, @Nullable Boolean hideCollections,
            @Nullable Boolean discoverable, @Nullable Boolean indexable, @Nullable Boolean sensitive,
            @Nullable Visibility privacy, @Nullable String language) {

        static final Source NONE = new Source(null, null, null, null, null, null, null, null);
    }

    private static final String FIELDS = "fields_attributes";

    private static final String BACKGROUND = "pleroma_background_image";

    /**
     * {@code fields_attributes[0][name]}, or {@code fields_attributes[][name]} for a list.
     */
    private static final Pattern FORM_FIELD = Pattern.compile("fields_attributes\\[(\\d*)]\\[(name|value)]");
    private static final Pattern FORM_SOURCE = Pattern.compile("source\\[(\\w+)]");

    /**
     * Pleroma's settings for what Elysium always does, with the only value each can have.
     */
    private static final Map<String, Boolean> FIXED_SETTINGS = Map.of(
            "hide_follows_count", false,
            "hide_followers_count", false,
            "hide_favorites", true,
            "allow_following_move", true,
            "accepts_chat_messages", false,
            "no_rich_text", false,
            "show_birthday", false);

    /**
     * A language tag's first subtag, from Pleroma's {@code en_US} as well as {@code en-US}.
     */
    private static final Pattern LANGUAGE_SEPARATOR = Pattern.compile("[-_]");

    /**
     * A form's fields and {@code source} settings are each sent as several keys, which are gathered up the way they'd be
     * nested in JSON.
     */
    static CredentialsRequest fromForm(MultiValueMap<String, String> form, Map<String, MultipartFile> files) {
        var values = new LinkedHashMap<String, Object>();
        var indexed = new TreeMap<Integer, Map<String, Object>>();
        var listed = new LinkedHashMap<String, List<String>>();
        var source = new LinkedHashMap<String, Object>();
        form.forEach((key, list) -> {
            var last = list.isEmpty() ? null : list.getLast();
            var field = FORM_FIELD.matcher(key);
            var setting = FORM_SOURCE.matcher(key);
            if (field.matches() && field.group(1).isEmpty()) {
                listed.put(field.group(2), list);
            } else if (field.matches()) {
                indexed.computeIfAbsent(index(field.group(1)), i -> new LinkedHashMap<>()).put(field.group(2), last);
            } else if (setting.matches()) {
                source.put(setting.group(1), last);
            } else {
                values.put(key, last);
            }
        });
        if (!indexed.isEmpty() || !listed.isEmpty()) {
            var fields = new ArrayList<Object>(indexed.values());
            for (var field : ProfileChange.NewField.zip(
                    listed.getOrDefault("name", List.of()), listed.getOrDefault("value", List.of()))) {
                fields.add(Map.of("name", field.name(), "value", field.value()));
            }
            values.put(FIELDS, fields);
        }
        if (!source.isEmpty()) {
            values.put("source", source);
        }
        return read(values, files);
    }

    static CredentialsRequest fromJson(Map<String, ?> body) {
        return read(body, Map.of());
    }

    private static CredentialsRequest read(Map<String, ?> values, Map<String, MultipartFile> files) {
        var change = ProfileChange.NONE;
        Boolean hide = null;
        String hideKey = null;
        String actorType = null;
        Boolean showRole = null;
        var source = Source.NONE;
        var removeBackground = false;
        Map<String, @Nullable Object> appSettings = Map.of();
        for (var entry : values.entrySet()) {
            var key = entry.getKey();
            var value = entry.getValue();
            switch (key) {
                case "display_name" -> change = change.withDisplayName(text(key, value));
                case "note" -> change = change.withNote(text(key, value));
                case FIELDS -> change = change.withFields(fields(value));
                case "hide_collections", "hide_follows", "hide_followers" -> {
                    if (!isEmpty(value)) {
                        var each = RequestParameters.flag(values, key);
                        if (hide != null && hide != each) {
                            throw new InvalidRequestException(
                                    "Validation failed: " + key + " has to be the same as " + hideKey);
                        }
                        hide = each;
                        hideKey = key;
                    }
                }
                case "show_role" -> {
                    if (!isEmpty(value)) {
                        showRole = RequestParameters.flag(values, key);
                    }
                }
                case "actor_type" -> {
                    if (!isEmpty(value)) {
                        actorType = text(key, value);
                    }
                }
                case "language" -> {
                    if (!isEmpty(value)) {
                        emailLanguage(key, value);
                    }
                }
                case "locked" -> {
                    if (!isEmpty(value)) {
                        change = change.withManuallyApprovesFollowers(RequestParameters.flag(values, key));
                    }
                }
                case "indexable" -> {
                    if (!isEmpty(value)) {
                        change = change.withIndexable(RequestParameters.flag(values, key));
                    }
                }
                case "discoverable" -> {
                    if (!isEmpty(value)) {
                        change = change.withDiscoverable(RequestParameters.flag(values, key));
                    }
                }
                case "bot" -> {
                    if (!isEmpty(value)) {
                        change = change.withBot(RequestParameters.flag(values, key));
                    }
                }
                case "is_cat" -> {
                    if (!isEmpty(value)) {
                        change = change.withCat(RequestParameters.flag(values, key));
                    }
                }
                case "avatar", "header" -> {
                    if (!isEmpty(value)) {
                        throw notFile(key);
                    }
                }
                case BACKGROUND -> {
                    if (!isEmpty(value)) {
                        throw notFile(key);
                    }
                    // A JSON null leaves it as it is, as on Pleroma, rather than removing it.
                    removeBackground = value != null;
                }
                case "avatar_description" -> change = description(change, ProfileImage.Slot.AVATAR, key, value);
                case "header_description" -> change = description(change, ProfileImage.Slot.HEADER, key, value);
                case BACKGROUND + "_description" ->
                        change = description(change, ProfileImage.Slot.BACKGROUND, key, value);
                case "source" -> source = source(value);
                case "pleroma_settings_store" -> appSettings = appSettings(key, value);
                default -> {
                    var fixed = FIXED_SETTINGS.get(key);
                    if (fixed != null && !isEmpty(value)) {
                        if (RequestParameters.flag(values, key) != fixed) {
                            throw new InvalidRequestException("Validation failed: " + key + " can only be " + fixed);
                        }
                    } else if (!isEmpty(value)) {
                        throw new InvalidRequestException("Validation failed: " + key + " can't be changed yet");
                    }
                }
            }
        }
        if (actorType != null) {
            change = actorType(change, actorType);
        }
        change = change.withAvatar(image(files.get("avatar"))).withHeader(image(files.get("header")));
        var background = image(files.get(BACKGROUND));
        change = change.withBackground(
                ProfileChange.Image.KEEP.equals(background) && removeBackground ? ProfileChange.Image.REMOVE : background);
        if (source.discoverable() != null && change.discoverable().isEmpty()) {
            change = change.withDiscoverable(source.discoverable());
        }
        if (source.indexable() != null && change.indexable().isEmpty()) {
            change = change.withIndexable(source.indexable());
        }
        if (hide == null) {
            hide = source.hideCollections();
        }
        return new CredentialsRequest(change, hide, showRole, source.quotePolicy(), source.quoteOthers(), source.sensitive(),
                source.privacy(), source.language(), appSettings);
    }

    /**
     * {@code bot} and {@code actor_type} can come in either order, so they're compared once both have been read.
     */
    private static ProfileChange actorType(ProfileChange change, String actorType) {
        var bot = switch (actorType) {
            case "Person" -> false;
            case "Service" -> true;
            default -> throw new InvalidRequestException("Validation failed: actor_type must be Person or Service");
        };
        if (change.bot().isPresent() && change.bot().get() != bot) {
            throw new InvalidRequestException("Validation failed: actor_type has to agree with bot");
        }
        return change.withBot(bot);
    }

    /**
     * Pleroma's list of languages for emails, such as {@code en,ja}, is accepted when emails would be in the first one.
     */
    private static void emailLanguage(String key, @Nullable Object value) {
        var first = text(key, value).split(",", -1)[0].strip();
        if (!LANGUAGE_SEPARATOR.split(first, -1)[0].equalsIgnoreCase("en")) {
            throw new InvalidRequestException("Validation failed: " + key + " can only be en, since emails are in English");
        }
    }

    /**
     * Only JSON can give it, since a form's values are all text.
     */
    private static Map<String, @Nullable Object> appSettings(String key, @Nullable Object value) {
        if (isEmpty(value)) {
            return Map.of();
        }
        if (!(value instanceof Map<?, ?> settings)) {
            throw new InvalidRequestException("Validation failed: " + key + " must be an object in a JSON body");
        }
        var changes = new LinkedHashMap<String, @Nullable Object>();
        settings.forEach((app, each) -> changes.put(String.valueOf(app), each));
        return changes;
    }

    /**
     * A JSON null leaves it as it is, and an empty value removes it.
     */
    private static ProfileChange description(
            ProfileChange change, ProfileImage.Slot slot, String key, @Nullable Object value) {
        return value == null ? change : change.withDescription(slot, text(key, value));
    }

    private static InvalidRequestException notFile(String key) {
        return new InvalidRequestException("Validation failed: " + key + " has to be a file in a multipart form");
    }

    private static String text(String key, @Nullable Object value) {
        return switch (value) {
            case null -> "";
            case String string -> string;
            default -> throw new InvalidRequestException("Validation failed: " + key + " must be a string");
        };
    }

    /**
     * JSON clients send the fields as a list, or as an object keyed by position like a form's, which are put in order.
     */
    private static List<ProfileChange.NewField> fields(@Nullable Object value) {
        List<?> entries = switch (value) {
            case null -> List.of();
            case String string when string.isEmpty() -> List.of();
            case List<?> list -> list;
            case Map<?, ?> map -> {
                var sorted = new TreeMap<Integer, Object>();
                map.forEach((position, entry) -> sorted.put(index(String.valueOf(position)), entry));
                yield List.copyOf(sorted.values());
            }
            default -> throw invalidFields();
        };
        var fields = new ArrayList<ProfileChange.NewField>();
        for (var entry : entries) {
            if (!(entry instanceof Map<?, ?> field)) {
                throw invalidFields();
            }
            fields.add(new ProfileChange.NewField(
                    text(FIELDS + " name", field.get("name")), text(FIELDS + " value", field.get("value"))));
        }
        return fields;
    }

    private static InvalidRequestException invalidFields() {
        return new InvalidRequestException(
                "Validation failed: " + FIELDS + " must be a list of fields, each with a name and a value");
    }

    private static int index(String position) {
        try {
            return Integer.parseInt(position);
        } catch (NumberFormatException e) {
            throw invalidFields();
        }
    }

    /**
     * @return the posting defaults it gives
     */
    private static Source source(@Nullable Object value) {
        if (isEmpty(value)) {
            return Source.NONE;
        }
        if (!(value instanceof Map<?, ?> source)) {
            throw new InvalidRequestException("Validation failed: source must be an object");
        }
        QuotePolicy quotePolicy = null;
        OtherQuotes quoteOthers = null;
        Boolean hideCollections = null;
        Boolean discoverable = null;
        Boolean indexable = null;
        Boolean sensitive = null;
        Visibility privacy = null;
        String language = null;
        for (var entry : source.entrySet()) {
            var key = String.valueOf(entry.getKey());
            if (key.equals("quote_others")) {
                if (!isEmpty(entry.getValue())) {
                    quoteOthers = entry.getValue() instanceof String others ? OtherQuotes.fromValue(others).orElse(null) : null;
                    if (quoteOthers == null) {
                        throw new InvalidRequestException(
                                "Validation failed: source[quote_others] must be reject or review");
                    }
                }
            } else if (key.equals("quote_policy")) {
                if (!isEmpty(entry.getValue())) {
                    quotePolicy = entry.getValue() instanceof String policy ? QuotePolicy.fromValue(policy).orElse(null) : null;
                    if (quotePolicy == null) {
                        throw new InvalidRequestException(
                                "Validation failed: source[quote_policy] must be public, followers, or nobody");
                    }
                }
            } else if (key.equals("hide_collections")) {
                if (!isEmpty(entry.getValue())) {
                    hideCollections = RequestParameters.flag(Map.of("source[hide_collections]", entry.getValue()),
                            "source[hide_collections]");
                }
            } else if (key.equals("discoverable")) {
                if (!isEmpty(entry.getValue())) {
                    discoverable = RequestParameters.flag(Map.of("source[discoverable]", entry.getValue()),
                            "source[discoverable]");
                }
            } else if (key.equals("indexable")) {
                if (!isEmpty(entry.getValue())) {
                    indexable = RequestParameters.flag(Map.of("source[indexable]", entry.getValue()), "source[indexable]");
                }
            } else if (key.equals("sensitive")) {
                if (!isEmpty(entry.getValue())) {
                    sensitive = RequestParameters.flag(Map.of("source[sensitive]", entry.getValue()), "source[sensitive]");
                }
            } else if (key.equals("privacy")) {
                if (!isEmpty(entry.getValue())) {
                    privacy = privacy(entry.getValue());
                }
            } else if (key.equals("language")) {
                language = language(entry.getValue());
            } else if (!isEmpty(entry.getValue())) {
                throw new InvalidRequestException("Validation failed: source[" + key + "] can't be changed yet");
            }
        }
        return new Source(quotePolicy, quoteOthers, hideCollections, discoverable, indexable, sensitive, privacy, language);
    }

    /**
     * @return empty for no default language
     */
    private static String language(@Nullable Object value) {
        return switch (value) {
            case null -> "";
            case String text when text.isBlank() -> "";
            case String text when StatusService.isLanguageCode(text.strip()) -> text.strip();
            default -> throw new InvalidRequestException("Validation failed: source[language] is not a language code");
        };
    }

    /**
     * Direct isn't a default, as on Mastodon, since a boost can't be direct.
     */
    private static Visibility privacy(@Nullable Object value) {
        return switch (value instanceof String text ? text : "") {
            case "public" -> Visibility.PUBLIC;
            case "unlisted" -> Visibility.UNLISTED;
            case "private" -> Visibility.PRIVATE;
            default -> throw new InvalidRequestException(
                    "Validation failed: source[privacy] must be public, unlisted, or private");
        };
    }

    private static boolean isEmpty(@Nullable Object value) {
        return value == null || "".equals(value);
    }

    /**
     * A file input left empty is sent with no name and no content.
     */
    private static ProfileChange.Image image(@Nullable MultipartFile file) {
        if (file == null || file.isEmpty()) {
            return ProfileChange.Image.KEEP;
        }
        try {
            return ProfileChange.Image.upload(file.getBytes());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
