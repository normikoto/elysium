package dev.biribiri.elysium.media;

/**
 * What an image is for, which decides the size it's made. These are Mastodon's sizes, which clients lay out for.
 *
 * <p>Avatars and headers are cropped to fill their shape exactly. Backgrounds and attachments keep their shape, and are
 * only scaled down to fit a number of pixels, which Mastodon gives as width × height. Fitting an area rather than a box
 * treats a tall image and a wide one the same.
 */
public enum ImageKind {
    AVATAR(400, 400, Fit.COVER),
    HEADER(1500, 500, Fit.COVER),
    /**
     * A profile's background, as Pleroma's API has it. Clients cover, tile, or center it behind screens of any shape, so
     * it isn't cropped to one.
     */
    BACKGROUND(3840, 2160, Fit.WITHIN),
    ATTACHMENT(3840, 2160, Fit.WITHIN),
    ATTACHMENT_PREVIEW(640, 360, Fit.WITHIN),
    /**
     * Custom emoji are shown at the height of a line of text, so this leaves room for high-density screens and for
     * clients that show them larger on their own.
     */
    EMOJI(256, 256, Fit.WITHIN),
    /**
     * The server's square icon, which browsers show as its favicon and apps beside its name. Apps' home-screen icons
     * are the largest use, and 512 pixels is what they ask for.
     */
    ICON(512, 512, Fit.COVER),
    /**
     * The server's thumbnail, which apps show in server listings. It's Mastodon's size, which is also the shape link
     * previews crop to.
     */
    THUMBNAIL(1200, 630, Fit.COVER);

    public enum Fit {
        /**
         * Scaled and cropped to exactly the kind's width and height.
         */
        COVER,
        /**
         * Scaled down to at most the kind's width × height in pixels, keeping its shape, and never scaled up.
         */
        WITHIN
    }

    private final int width;
    private final int height;
    private final Fit fit;

    ImageKind(int width, int height, Fit fit) {
        this.width = width;
        this.height = height;
        this.fit = fit;
    }

    public int width() {
        return width;
    }

    public int height() {
        return height;
    }

    public Fit fit() {
        return fit;
    }

    public long pixels() {
        return (long) width * height;
    }
}
