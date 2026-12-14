package dev.biribiri.elysium.federation.http;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The defaults that the integration tests can't check, because their shared configuration overrides them.
 */
class FederationPropertiesTests {

    @Test
    void signedFetchesAreRequiredByDefault() {
        assertThat(bind(Map.of()).authorizedFetch()).isTrue();
    }

    @Test
    void signedFetchesCanBeTurnedOff() {
        assertThat(bind(Map.of("elysium.federation.authorized-fetch", "false")).authorizedFetch()).isFalse();
    }

    private static FederationProperties bind(Map<String, String> properties) {
        return new Binder(new MapConfigurationPropertySource(properties))
                .bindOrCreate("elysium.federation", FederationProperties.class);
    }
}
