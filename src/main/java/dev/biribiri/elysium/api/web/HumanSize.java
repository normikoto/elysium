package dev.biribiri.elysium.api.web;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.List;

/**
 * Writes sizes for people to read as Mastodon does, with up to three digits, such as {@code 1.21 MB}.
 */
final class HumanSize {

    static final String UNIT = "bytes";

    private static final List<String> UNITS = List.of("KB", "MB", "GB", "TB", "PB", "EB");

    private HumanSize() {
    }

    static String of(long bytes) {
        if (bytes < 1024) {
            return bytes + (bytes == 1 ? " Byte" : " Bytes");
        }
        var unit = (63 - Long.numberOfLeadingZeros(bytes)) / 10;
        var size = BigDecimal.valueOf(bytes).divide(BigDecimal.valueOf(1L << (10 * unit)), MathContext.DECIMAL64);
        // Four digits before the point are all kept, since 1023 KB isn't 1020 KB.
        var digits = size.compareTo(BigDecimal.valueOf(1000)) >= 0 ? 4 : 3;
        return size.round(new MathContext(digits, RoundingMode.HALF_UP)).stripTrailingZeros().toPlainString()
                + " " + UNITS.get(unit - 1);
    }
}
