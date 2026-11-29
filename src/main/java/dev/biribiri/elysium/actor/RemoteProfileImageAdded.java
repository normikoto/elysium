package dev.biribiri.elysium.actor;

import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;

import java.util.UUID;

/**
 * An account on another server has an avatar, header, or background that isn't kept here yet, so it can be downloaded.
 *
 * <p>These are booleans rather than a set of {@link ProfileImage.Slot}s because events are stored, and one stored before
 * backgrounds were downloaded has no {@code background}, which reads as false. Jackson refuses a missing primitive unless
 * it's told what it stands for.
 *
 * @param avatar     whether its avatar needs downloading
 * @param header     whether its header needs downloading
 * @param background whether its background needs downloading
 */
public record RemoteProfileImageAdded(
        UUID actorId, boolean avatar, boolean header, @JsonSetter(nulls = Nulls.AS_EMPTY) boolean background) {
}
