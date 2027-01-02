package dev.biribiri.elysium.actor;

import dev.biribiri.elysium.actor.internal.InstanceBrandingRepository;
import dev.biribiri.elysium.actor.internal.InstanceBrandingRepository.Slot;
import dev.biribiri.elysium.media.ImageKind;
import dev.biribiri.elysium.media.Images;
import dev.biribiri.elysium.media.InvalidImageException;
import dev.biribiri.elysium.media.StoredImage;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.net.URI;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/**
 * The server's name, description, icon, and thumbnail, which admins set, and apps, pages, and other servers show.
 * Without a name, the server shows its domain.
 *
 * <p>Images are limited to the size of a profile's images, which the upload limits already allow on any page. Their
 * URLs are to the first frame, since favicons and link previews shouldn't move.
 */
@Service
public class InstanceBranding {

    public static final int MAX_NAME_LENGTH = 100;
    public static final int MAX_DESCRIPTION_LENGTH = 5000;
    /**
     * The icon's width and height, written as Mastodon's API and web app manifests write them.
     */
    public static final String ICON_SIZE = ImageKind.ICON.width() + "x" + ImageKind.ICON.height();

    private final InstanceBrandingRepository branding;
    private final InstanceDescription description;
    private final Images images;
    private final ProfileProperties profiles;
    private final InstanceProperties instance;
    private final TransactionTemplate transaction;

    InstanceBranding(InstanceBrandingRepository branding, InstanceDescription description, Images images,
                     ProfileProperties profiles, InstanceProperties instance, PlatformTransactionManager transactionManager) {
        this.branding = branding;
        this.description = description;
        this.images = images;
        this.profiles = profiles;
        this.instance = instance;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    /**
     * What's set, with images as URLs, read at once so a page doesn't query for each.
     *
     * @param name      the server's name, or its domain if none is set
     * @param savedName the name as saved, empty if none is set
     */
    public record Current(String name, String savedName, @Nullable URI iconUrl,
                          @Nullable URI thumbnailUrl, String thumbnailDescription) {
    }

    public Current current() {
        var saved = branding.find();
        return new Current(
                saved.name().isEmpty() ? instance.accountDomain() : saved.name(),
                saved.name(),
                url(saved.icon()),
                url(saved.thumbnail()),
                saved.thumbnailDescription());
    }

    /**
     * Blank text clears either.
     *
     * @param text the description, or null to keep the saved one
     * @throws InvalidBrandingException if either is invalid, and then neither is saved
     */
    public void saveText(String name, @Nullable String text) {
        var strippedName = name.strip();
        if (strippedName.codePointCount(0, strippedName.length()) > MAX_NAME_LENGTH) {
            throw new InvalidBrandingException("The name can be at most " + MAX_NAME_LENGTH + " characters");
        }
        if (text == null) {
            branding.saveName(strippedName, Instant.now());
            return;
        }
        checkDescription(text);
        transaction.executeWithoutResult(_ -> {
            branding.saveName(strippedName, Instant.now());
            description.save(text);
        });
    }

    private static void checkDescription(String text) {
        if (text.length() > MAX_DESCRIPTION_LENGTH) {
            throw new InvalidBrandingException(
                    "The description can't be longer than %d characters.".formatted(MAX_DESCRIPTION_LENGTH));
        }
        if (text.indexOf(0) >= 0) {
            throw new InvalidBrandingException("The description contains invalid characters.");
        }
    }

    /**
     * Checks an image's size before it's read, with the message {@link #replaceIcon} would give.
     *
     * @throws InvalidBrandingException if it's too large
     */
    public void checkImageSize(long size) {
        try {
            Images.checkSize(size, profiles.maxImageSize());
        } catch (InvalidImageException e) {
            throw new InvalidBrandingException(Objects.requireNonNull(e.getMessage()));
        }
    }

    /**
     * The largest image the icon or thumbnail can be, as admins are told it.
     */
    public String describeMaxImageSize() {
        return Images.describe(profiles.maxImageSize());
    }

    /**
     * @throws InvalidBrandingException if the image can't be used, and then the old one is kept
     */
    public void replaceIcon(byte[] image) {
        replace(Slot.ICON, ImageKind.ICON, image, "");
    }

    /**
     * @throws InvalidBrandingException if the image can't be used, and then the old one is kept
     */
    public void replaceThumbnail(byte[] image, String altText) {
        checkDescription(altText);
        replace(Slot.THUMBNAIL, ImageKind.THUMBNAIL, image, altText.strip());
    }

    public void saveThumbnailDescription(String altText) {
        checkDescription(altText);
        if (!branding.saveThumbnailDescription(altText.strip(), Instant.now())) {
            throw new InvalidBrandingException("Choose an image");
        }
    }

    /**
     * Safe to repeat, and when there's no icon.
     */
    public void removeIcon() {
        save(Slot.ICON, null, "").ifPresent(images::delete);
    }

    /**
     * Safe to repeat, and when there's no thumbnail.
     */
    public void removeThumbnail() {
        save(Slot.THUMBNAIL, null, "").ifPresent(images::delete);
    }

    private void replace(Slot slot, ImageKind kind, byte[] image, String altText) {
        StoredImage stored;
        try {
            stored = images.store(image, kind, profiles.maxImageSize());
        } catch (InvalidImageException e) {
            throw new InvalidBrandingException(Objects.requireNonNull(e.getMessage()));
        }
        Optional<StoredImage> replaced;
        try {
            replaced = save(slot, stored, altText);
        } catch (RuntimeException e) {
            images.delete(stored);
            throw e;
        }
        replaced.ifPresent(images::delete);
    }

    private Optional<StoredImage> save(Slot slot, @Nullable StoredImage image, String altText) {
        return Objects.requireNonNull(transaction.execute(_ -> {
            var old = branding.lockImage(slot);
            branding.saveImage(slot, image, altText, Instant.now());
            return old;
        }));
    }

    private @Nullable URI url(@Nullable StoredImage image) {
        return image == null ? null : instance.resolve(Images.pathOf(image.staticName()));
    }
}
