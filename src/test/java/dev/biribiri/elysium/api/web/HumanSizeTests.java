package dev.biribiri.elysium.api.web;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

class HumanSizeTests {

    @ParameterizedTest
    @CsvSource({
            "0, 0 Bytes",
            "1, 1 Byte",
            "1023, 1023 Bytes",
            "1024, 1 KB",
            "1536, 1.5 KB",
            "1234567, 1.18 MB",
            "104857600, 100 MB",
            "1047527424, 999 MB",
            "1072693248, 1023 MB",
            "9223372036854775807, 8 EB"
    })
    void keepsThreeDigits(long bytes, String expected) {
        assertThat(HumanSize.of(bytes)).isEqualTo(expected);
    }
}
