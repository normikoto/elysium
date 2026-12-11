package dev.biribiri.elysium.actor;

import dev.biribiri.elysium.media.ImageKind;
import org.jspecify.annotations.Nullable;

import java.net.URI;
import java.util.Arrays;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Where a profile's avatar, header, or background is served.
 *
 * @param path       relative to the server's base URL, which is under {@link #PROXY_PATH} for an image on another server
 *                   that isn't kept here but can be, or null for one that's only linked to
 * @param staticPath the first frame, for clients set not to play animations. It's {@code path} for an image that isn't
 *                   animated.
 * @param remoteUrl  where an account on another server has the image, or null for a local account's
 * @param description what it shows, as plain text, or null if there's none
 */
public record ProfileImage(
        @Nullable String path, @Nullable String staticPath, @Nullable URI remoteUrl, @Nullable String description) {

    /**
     * Where an account on another server's images are served from while they aren't kept here. A request for one
     * downloads it.
     */
    public static final String PROXY_PATH = "/media_proxy/accounts/";

    public static final String STATIC = "static";

    /**
     * Which of a profile's images it is. Each has its own columns, named after it, and its own path under
     * {@link #PROXY_PATH}.
     */
    public enum Slot {
        AVATAR("avatar", ImageKind.AVATAR),
        HEADER("header", ImageKind.HEADER),
        /**
         * Pleroma's profile background, which Sharkey and Akkoma send as {@code backgroundUrl}.
         */
        BACKGROUND("background", ImageKind.BACKGROUND);

        private final String key;
        private final ImageKind kind;

        Slot(String key, ImageKind kind) {
            this.key = key;
            this.kind = kind;
        }

        /**
         * What its columns start with, and its segment of the proxy path.
         */
        public String key() {
            return key;
        }

        /**
         * The size it's encoded at.
         */
        public ImageKind kind() {
            return kind;
        }

        /**
         * @return empty if no slot has the key
         */
        public static Optional<Slot> ofKey(String key) {
            return Arrays.stream(values()).filter(slot -> slot.key.equals(key)).findFirst();
        }
    }

    public static String proxyPathOf(UUID actorId, Slot slot, boolean still) {
        return PROXY_PATH + actorId + "/" + slot.key() + (still ? "/" + STATIC : "");
    }

    /**
     * A local account's.
     */
    public ProfileImage(String path, String staticPath) {
        this(path, staticPath, null, null);
    }

    /**
     * Whether it's served through {@link #PROXY_PATH}, rather than from a copy kept here.
     */
    public boolean isProxied() {
        return path != null && path.startsWith(PROXY_PATH);
    }

    /**
     * The copy kept here or the proxy if there is one, and otherwise its server's, as for attachments that aren't kept.
     *
     * @param still whether to give the first frame
     */
    public URI url(InstanceProperties instance, boolean still) {
        if (path == null) {
            return Objects.requireNonNull(remoteUrl, "An image that isn't served here is linked to");
        }
        return instance.resolve(still ? Objects.requireNonNull(staticPath, "An image served here has a first frame") : path);
    }
}
