package dev.biribiri.elysium.actor;

import dev.biribiri.elysium.actor.internal.InstanceBackgroundRepository;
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
 * The server's background, which admins set and Pleroma's frontends show behind everything. It's sized as a profile's
 * background is, and limited to the size of a profile's images, which the upload limits already allow on any page.
 */
@Service
public class InstanceBackground {

    private final InstanceBackgroundRepository backgrounds;
    private final Images images;
    private final ProfileProperties profiles;
    private final InstanceProperties instance;
    private final TransactionTemplate transaction;

    InstanceBackground(InstanceBackgroundRepository backgrounds, Images images, ProfileProperties profiles,
                       InstanceProperties instance, PlatformTransactionManager transactionManager) {
        this.backgrounds = backgrounds;
        this.images = images;
        this.profiles = profiles;
        this.instance = instance;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    /**
     * Where the background is served, or empty if there isn't one.
     */
    public Optional<URI> url() {
        return backgrounds.find().map(image -> instance.resolve(Images.pathOf(image.name())));
    }

    /**
     * Checks an image's size before it's read, with the message {@link #replace} would give.
     *
     * @throws InvalidBackgroundException if it's too large
     */
    public void checkImageSize(long size) {
        try {
            Images.checkSize(size, profiles.maxImageSize());
        } catch (InvalidImageException e) {
            throw new InvalidBackgroundException(Objects.requireNonNull(e.getMessage()));
        }
    }

    /**
     * The largest image the background can be, as admins are told it.
     */
    public String describeMaxImageSize() {
        return Images.describe(profiles.maxImageSize());
    }

    /**
     * @throws InvalidBackgroundException if the image can't be used, and then the old one is kept
     */
    public void replace(byte[] image) {
        StoredImage stored;
        try {
            stored = images.store(image, ImageKind.BACKGROUND, profiles.maxImageSize());
        } catch (InvalidImageException e) {
            throw new InvalidBackgroundException(Objects.requireNonNull(e.getMessage()));
        }
        Optional<StoredImage> replaced;
        try {
            replaced = save(stored);
        } catch (RuntimeException e) {
            images.delete(stored);
            throw e;
        }
        replaced.ifPresent(images::delete);
    }

    /**
     * Safe to repeat, and when there's no background.
     */
    public void remove() {
        save(null).ifPresent(images::delete);
    }

    private Optional<StoredImage> save(@Nullable StoredImage image) {
        return Objects.requireNonNull(transaction.execute(status -> {
            var old = backgrounds.lock();
            backgrounds.save(image, Instant.now());
            return old;
        }));
    }
}
