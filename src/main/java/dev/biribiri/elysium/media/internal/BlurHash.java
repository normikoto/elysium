package dev.biribiri.elysium.media.internal;

import com.sksamuel.scrimage.ImmutableImage;

/**
 * Encodes the blurred preview that clients show while an image loads, as Mastodon does.
 */
final class BlurHash {

    private static final String BASE83 = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz#$%*+,-.:;=?@[]^_{|}~";
    private static final int COMPONENTS_X = 4;
    private static final int COMPONENTS_Y = 3;
    private static final int SAMPLE_SIZE = 32;

    private BlurHash() {
    }

    // https://github.com/woltapp/blurhash/blob/master/Algorithm.md
    static String encode(ImmutableImage image) {
        var scale = Math.min(1.0, (double) SAMPLE_SIZE / Math.max(image.width, image.height));
        var width = Math.max(COMPONENTS_X, (int) Math.round(image.width * scale));
        var height = Math.max(COMPONENTS_Y, (int) Math.round(image.height * scale));
        var pixels = image.scaleTo(width, height).argbints();
        var colors = new Color[pixels.length];
        for (var i = 0; i < pixels.length; i++) {
            var pixel = pixels[i];
            // BlurHash has no alpha. Mastodon ignores it, so a transparent image gets the same hash there as here.
            colors[i] = new Color(linear((pixel >>> 16) & 255), linear((pixel >>> 8) & 255), linear(pixel & 255));
        }

        var components = new Color[COMPONENTS_X * COMPONENTS_Y];
        var maxAc = 0.0;
        for (var y = 0; y < COMPONENTS_Y; y++) {
            for (var x = 0; x < COMPONENTS_X; x++) {
                var index = y * COMPONENTS_X + x;
                var component = coefficient(colors, width, height, x, y);
                components[index] = component;
                if (index != 0) {
                    maxAc = Math.max(maxAc, component.maxMagnitude());
                }
            }
        }

        var quantizedMax = Math.clamp((int) Math.floor(maxAc * 166 - 0.5), 0, 82);
        var acScale = (quantizedMax + 1) / 166.0;
        var hash = new StringBuilder(4 + 2 * components.length);
        append(hash, (COMPONENTS_X - 1) + (COMPONENTS_Y - 1) * 9, 1);
        append(hash, quantizedMax, 1);
        var dc = components[0];
        append(hash, (srgb(dc.red()) << 16) | (srgb(dc.green()) << 8) | srgb(dc.blue()), 4);
        for (var i = 1; i < components.length; i++) {
            var ac = components[i];
            append(hash, quantize(ac.red() / acScale) * 19 * 19
                    + quantize(ac.green() / acScale) * 19 + quantize(ac.blue() / acScale), 2);
        }
        return hash.toString();
    }

    private static Color coefficient(Color[] colors, int width, int height, int componentX, int componentY) {
        var red = 0.0;
        var green = 0.0;
        var blue = 0.0;
        for (var y = 0; y < height; y++) {
            var vertical = Math.cos(Math.PI * componentY * y / height);
            for (var x = 0; x < width; x++) {
                var basis = vertical * Math.cos(Math.PI * componentX * x / width);
                var color = colors[y * width + x];
                red += basis * color.red();
                green += basis * color.green();
                blue += basis * color.blue();
            }
        }
        var normalization = (componentX == 0 && componentY == 0 ? 1.0 : 2.0) / colors.length;
        return new Color(red * normalization, green * normalization, blue * normalization);
    }

    private static double linear(int component) {
        var srgb = component / 255.0;
        return srgb <= 0.04045 ? srgb / 12.92 : Math.pow((srgb + 0.055) / 1.055, 2.4);
    }

    private static int srgb(double component) {
        var linear = Math.clamp(component, 0, 1);
        var srgb = linear <= 0.0031308 ? 12.92 * linear : 1.055 * Math.pow(linear, 1.0 / 2.4) - 0.055;
        return (int) Math.round(255 * srgb);
    }

    private static int quantize(double component) {
        var signedRoot = Math.copySign(Math.sqrt(Math.abs(component)), component);
        return Math.clamp((int) Math.floor(signedRoot * 9 + 9.5), 0, 18);
    }

    private static void append(StringBuilder hash, int value, int digits) {
        var start = hash.length();
        hash.setLength(start + digits);
        for (var index = start + digits - 1; index >= start; index--) {
            hash.setCharAt(index, BASE83.charAt(value % 83));
            value /= 83;
        }
    }

    private record Color(double red, double green, double blue) {

        double maxMagnitude() {
            return Math.max(Math.abs(red), Math.max(Math.abs(green), Math.abs(blue)));
        }
    }
}
