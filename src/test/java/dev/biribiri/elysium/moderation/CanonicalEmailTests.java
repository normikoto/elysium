package dev.biribiri.elysium.moderation;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class CanonicalEmailTests {

    /** From {@code printf 'alice@mail.example' | sha256sum}. */
    private static final String ALICE = "e29f4fb165e275d7e0fbbb5f7891bf1d1a69070aebb661cfdc3b3231f923967a";

    @ParameterizedTest
    @ValueSource(strings = {
            "alice@mail.example",
            "Alice@Mail.EXAMPLE",
            "a.l.ice@mail.example",
            "alice+spam@mail.example",
            "a.lice+one+two@mail.example.",
            " alice@mail.example ",
    })
    void variantsHaveTheHashMastodonGivesThem(String variant) {
        assertThat(CanonicalEmail.hash(variant)).contains(ALICE);
    }

    @Test
    void otherAddressesHaveOtherHashes() {
        assertThat(CanonicalEmail.hash("alicia@mail.example")).isPresent().isNotEqualTo(CanonicalEmail.hash("alice@mail.example"));
        assertThat(CanonicalEmail.hash("alice@sub.mail.example")).isNotEqualTo(CanonicalEmail.hash("alice@mail.example"));
    }

    @Test
    void aUnicodeDomainIsTheSameAsItsEncodedForm() {
        assertThat(CanonicalEmail.hash("alice@b\u00fccher.example"))
                .isPresent()
                .isEqualTo(CanonicalEmail.hash("alice@xn--bcher-kva.example"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "alice", "@mail.example", "alice@", "a@b@mail.example", "al ice@mail.example"})
    void refusesWhatIsntAnAddress(String value) {
        assertThat(CanonicalEmail.hash(value)).isEmpty();
    }
}
