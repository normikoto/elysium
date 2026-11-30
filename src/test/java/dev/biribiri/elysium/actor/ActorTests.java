package dev.biribiri.elysium.actor;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class ActorTests {

    @Test
    void namesTheServerOnlyWhenTheAddressShowsAnotherDomain() {
        assertThat(actor("social.example", "bob@accounts.example").serverNotInAddress()).isEqualTo("social.example");
        assertThat(actor("social.example", "bob@Social.Example").serverNotInAddress()).isNull();
        assertThat(actor("social.example", null).serverNotInAddress()).isNull();
    }

    @Test
    void ignoresThePortAsDomainBlocksDo() {
        assertThat(actor("social.example:8443", "bob@social.example").serverNotInAddress()).isNull();
        assertThat(actor("social.example:8443", "bob@accounts.example").serverNotInAddress())
                .isEqualTo("social.example");
    }

    private static Actor actor(String domain, @Nullable String webfinger) {
        var uri = URI.create("https://" + domain + "/users/bob");
        var now = Instant.now();
        return new Actor(UUID.randomUUID(), uri, "bob", domain, URI.create(uri + "/inbox"), null, null, null, now, now,
                null, null, webfinger);
    }
}
