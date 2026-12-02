package dev.biribiri.elysium.jobs;

import org.jspecify.annotations.Nullable;

/**
 * A job failed for a reason that's expected and may pass, such as another server answering with an error. It's tried again,
 * and logged without a stack trace, since the message says all there is to know. The message is shown to admins, so it
 * mustn't include the contents of an activity.
 */
public class TemporaryJobFailure extends RuntimeException {

    public TemporaryJobFailure(@Nullable String message) {
        super(message);
    }

    public TemporaryJobFailure(@Nullable String message, Throwable cause) {
        super(message, cause);
    }
}
