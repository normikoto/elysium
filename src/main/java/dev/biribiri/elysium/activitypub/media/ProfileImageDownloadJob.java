package dev.biribiri.elysium.activitypub.media;

import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import dev.biribiri.elysium.actor.ProfileImage;
import dev.biribiri.elysium.jobs.QueuedJob;

import java.time.Instant;
import java.util.UUID;

/**
 * Downloads an image of an account on another server's profile, through {@link MediaDownloads}.
 *
 * <p>The image is two booleans rather than a {@link ProfileImage.Slot} because jobs queued before backgrounds were
 * downloaded only have {@code header}, and a missing {@code background} reads as false. Jackson refuses a missing
 * primitive unless it's told what it stands for.
 *
 * @param header     whether it's the header
 * @param background whether it's the background. When neither is set, it's the avatar
 */
record ProfileImageDownloadJob(
        UUID actorId, boolean header, @JsonSetter(nulls = Nulls.AS_EMPTY) boolean background, Instant queuedAt)
        implements QueuedJob {

    ProfileImageDownloadJob(UUID actorId, ProfileImage.Slot slot, Instant queuedAt) {
        this(actorId, slot == ProfileImage.Slot.HEADER, slot == ProfileImage.Slot.BACKGROUND, queuedAt);
    }

    ProfileImage.Slot slot() {
        if (background) {
            return ProfileImage.Slot.BACKGROUND;
        }
        return header ? ProfileImage.Slot.HEADER : ProfileImage.Slot.AVATAR;
    }
}
