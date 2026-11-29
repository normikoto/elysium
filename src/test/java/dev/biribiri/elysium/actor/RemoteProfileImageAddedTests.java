package dev.biribiri.elysium.actor;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class RemoteProfileImageAddedTests {

    /**
     * Events are stored, and one stored before backgrounds were downloaded has no {@code background}.
     */
    @Test
    void readsAnEventStoredBeforeBackgrounds() {
        var actorId = UUID.randomUUID();

        var event = JsonMapper.builder().build().readValue("""
                {"actorId":"%s","avatar":true,"header":false}""".formatted(actorId), RemoteProfileImageAdded.class);

        assertThat(event).isEqualTo(new RemoteProfileImageAdded(actorId, true, false, false));
    }
}
