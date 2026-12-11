package dev.biribiri.elysium.actor;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Changes to a profile. Whatever's empty or {@link Image#KEEP} stays as it is.
 *
 * @param fields all the fields the profile should have, in order, replacing the ones it has
 * @param background Pleroma's profile background
 * @param descriptions the images' new descriptions, where a blank one removes it. An image that's removed loses its
 *                     description too
 * @param manuallyApprovesFollowers whether requests to follow the account should wait for its approval
 * @param indexable whether anyone's search should find its public statuses
 * @param discoverable whether it should be listed in the directory
 * @param bot       whether it's an automated account
 * @param cat       Misskey's {@code isCat}
 * @param approvesFollowed whether requests from accounts it follows are approved straight away, while it approves its
 *                         followers by hand. Other servers never see it, so changing only this isn't a profile update
 */
public record ProfileChange(
        Optional<String> displayName,
        Optional<String> note,
        Optional<List<NewField>> fields,
        Image avatar,
        Image header,
        Image background,
        Optional<Boolean> manuallyApprovesFollowers,
        Optional<Boolean> indexable,
        Optional<Boolean> discoverable,
        Optional<Boolean> bot,
        Optional<Boolean> cat,
        Optional<Boolean> approvesFollowed,
        Map<ProfileImage.Slot, String> descriptions) {

    public static final ProfileChange NONE = new ProfileChange(
            Optional.empty(), Optional.empty(), Optional.empty(), Image.KEEP, Image.KEEP, Image.KEEP, Optional.empty(),
            Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Map.of());

    public ProfileChange {
        Objects.requireNonNull(displayName);
        Objects.requireNonNull(note);
        fields = fields.map(List::copyOf);
        Objects.requireNonNull(avatar);
        Objects.requireNonNull(header);
        Objects.requireNonNull(background);
        Objects.requireNonNull(manuallyApprovesFollowers);
        Objects.requireNonNull(indexable);
        Objects.requireNonNull(discoverable);
        Objects.requireNonNull(bot);
        Objects.requireNonNull(cat);
        Objects.requireNonNull(approvesFollowed);
        descriptions = Map.copyOf(descriptions);
    }

    public record NewField(String name, String value) {
        public NewField {
            Objects.requireNonNull(name);
            Objects.requireNonNull(value);
        }

        /**
         * Pairs names and values sent as two lists, as forms send them. The shorter list is padded with empty strings.
         */
        public static List<NewField> zip(List<String> names, List<String> values) {
            var fields = new ArrayList<NewField>();
            for (var i = 0; i < Math.max(names.size(), values.size()); i++) {
                fields.add(new NewField(i < names.size() ? names.get(i) : "", i < values.size() ? values.get(i) : ""));
            }
            return fields;
        }
    }

    /**
     * What to do with an image.
     */
    public sealed interface Image {
        Image KEEP = new Keep();
        Image REMOVE = new Remove();

        static Image upload(byte[] file) {
            return new Upload(file);
        }

        record Keep() implements Image {
        }

        record Remove() implements Image {
        }

        record Upload(byte[] file) implements Image {
            public Upload {
                Objects.requireNonNull(file);
            }
        }
    }

    public ProfileChange withDisplayName(String value) {
        return new ProfileChange(Optional.of(value), note, fields, avatar, header, background,
                manuallyApprovesFollowers, indexable, discoverable, bot, cat, approvesFollowed, descriptions);
    }

    public ProfileChange withNote(String value) {
        return new ProfileChange(displayName, Optional.of(value), fields, avatar, header, background,
                manuallyApprovesFollowers, indexable, discoverable, bot, cat, approvesFollowed, descriptions);
    }

    public ProfileChange withFields(List<NewField> value) {
        return new ProfileChange(displayName, note, Optional.of(value), avatar, header, background,
                manuallyApprovesFollowers, indexable, discoverable, bot, cat, approvesFollowed, descriptions);
    }

    public ProfileChange withAvatar(Image value) {
        return new ProfileChange(displayName, note, fields, value, header, background, manuallyApprovesFollowers,
                indexable, discoverable, bot, cat, approvesFollowed, descriptions);
    }

    public ProfileChange withHeader(Image value) {
        return new ProfileChange(displayName, note, fields, avatar, value, background, manuallyApprovesFollowers,
                indexable, discoverable, bot, cat, approvesFollowed, descriptions);
    }

    public ProfileChange withBackground(Image value) {
        return new ProfileChange(displayName, note, fields, avatar, header, value, manuallyApprovesFollowers, indexable,
                discoverable, bot, cat, approvesFollowed, descriptions);
    }

    public ProfileChange withManuallyApprovesFollowers(boolean value) {
        return new ProfileChange(displayName, note, fields, avatar, header, background, Optional.of(value), indexable,
                discoverable, bot, cat, approvesFollowed, descriptions);
    }

    public ProfileChange withIndexable(boolean value) {
        return new ProfileChange(displayName, note, fields, avatar, header, background, manuallyApprovesFollowers,
                Optional.of(value), discoverable, bot, cat, approvesFollowed, descriptions);
    }

    public ProfileChange withDiscoverable(boolean value) {
        return new ProfileChange(displayName, note, fields, avatar, header, background, manuallyApprovesFollowers,
                indexable, Optional.of(value), bot, cat, approvesFollowed, descriptions);
    }

    public ProfileChange withBot(boolean value) {
        return new ProfileChange(displayName, note, fields, avatar, header, background, manuallyApprovesFollowers,
                indexable, discoverable, Optional.of(value), cat, approvesFollowed, descriptions);
    }

    public ProfileChange withCat(boolean value) {
        return new ProfileChange(displayName, note, fields, avatar, header, background, manuallyApprovesFollowers,
                indexable, discoverable, bot, Optional.of(value), approvesFollowed, descriptions);
    }

    public ProfileChange withApprovesFollowed(boolean value) {
        return new ProfileChange(displayName, note, fields, avatar, header, background, manuallyApprovesFollowers,
                indexable, discoverable, bot, cat, Optional.of(value), descriptions);
    }

    /**
     * @param value blank to remove it
     */
    public ProfileChange withDescription(ProfileImage.Slot slot, String value) {
        var changed = new EnumMap<ProfileImage.Slot, String>(ProfileImage.Slot.class);
        changed.putAll(descriptions);
        changed.put(slot, value);
        return new ProfileChange(displayName, note, fields, avatar, header, background, manuallyApprovesFollowers,
                indexable, discoverable, bot, cat, approvesFollowed, changed);
    }

    public boolean isEmpty() {
        return equals(NONE);
    }
}
