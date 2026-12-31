package dev.biribiri.elysium.notification;

import org.jspecify.annotations.Nullable;

import java.util.Arrays;
import java.util.Optional;

/**
 * What an account does with notifications from each kind of sender, with Mastodon's names. A sender the account accepted
 * a request from, and an admin's mention, always get through.
 *
 * @param forLimitedAccounts for accounts that an admin has limited, or whose servers are limited, which the account doesn't
 *                           follow
 */
public record NotificationPolicy(Treatment forNotFollowing, Treatment forNotFollowers, Treatment forNewAccounts,
                                 Treatment forPrivateMentions, Treatment forLimitedAccounts, Treatment forBots) {

    public static final NotificationPolicy DEFAULT = new NotificationPolicy(Treatment.ACCEPT, Treatment.ACCEPT,
            Treatment.ACCEPT, Treatment.FILTER, Treatment.FILTER, Treatment.ACCEPT);

    /**
     * In order of strictness, so that when several apply, the strictest one decides.
     */
    public enum Treatment {
        ACCEPT("accept"),
        FILTER("filter"),
        DROP("drop");

        private final String value;

        Treatment(String value) {
            this.value = value;
        }

        public String value() {
            return value;
        }

        public static Optional<Treatment> fromValue(String value) {
            return Arrays.stream(values()).filter(treatment -> treatment.value.equals(value)).findFirst();
        }

        /**
         * Whether this keeps a notification out of the account's notifications, by filtering or dropping it.
         */
        public boolean keepsOut() {
            return this != ACCEPT;
        }

        public Treatment stricter(Treatment other) {
            return compareTo(other) >= 0 ? this : other;
        }
    }

    /**
     * Each one that's null stays as it is.
     */
    public record Change(@Nullable Treatment forNotFollowing, @Nullable Treatment forNotFollowers,
                         @Nullable Treatment forNewAccounts, @Nullable Treatment forPrivateMentions,
                         @Nullable Treatment forLimitedAccounts, @Nullable Treatment forBots) {
    }

    /**
     * A change from Mastodon's older policy, which only knows whether each kind of sender is filtered. Each one that's
     * null stays as it is.
     */
    public record FilterChange(@Nullable Boolean notFollowing, @Nullable Boolean notFollowers,
                               @Nullable Boolean newAccounts, @Nullable Boolean privateMentions,
                               @Nullable Boolean bots) {
    }

    /**
     * Pleroma's {@code block_from_strangers}, which is on while notifications from accounts the account doesn't follow
     * are kept out of its notifications, whether they're dropped or filtered.
     */
    public boolean blocksStrangers() {
        return forNotFollowing.keepsOut();
    }

    /**
     * Turns {@link #blocksStrangers()} on by dropping what's from strangers, unless they're already filtered, and off by
     * accepting it.
     */
    NotificationPolicy blockingStrangers(boolean block) {
        if (block == blocksStrangers()) return this;
        return with(new Change(block ? Treatment.DROP : Treatment.ACCEPT, null, null, null, null, null));
    }

    NotificationPolicy with(FilterChange change) {
        return with(new Change(
                filtering(forNotFollowing, change.notFollowing()),
                filtering(forNotFollowers, change.notFollowers()),
                filtering(forNewAccounts, change.newAccounts()),
                filtering(forPrivateMentions, change.privateMentions()),
                null,
                filtering(forBots, change.bots())));
    }

    private static Treatment filtering(Treatment current, @Nullable Boolean filter) {
        // A dropped sender also reads as filtered, so a client that sends back what it read mustn't loosen the policy.
        if (filter == null || filter == current.keepsOut()) return current;
        return filter ? Treatment.FILTER : Treatment.ACCEPT;
    }

    NotificationPolicy with(Change change) {
        return new NotificationPolicy(
                change.forNotFollowing() == null ? forNotFollowing : change.forNotFollowing(),
                change.forNotFollowers() == null ? forNotFollowers : change.forNotFollowers(),
                change.forNewAccounts() == null ? forNewAccounts : change.forNewAccounts(),
                change.forPrivateMentions() == null ? forPrivateMentions : change.forPrivateMentions(),
                change.forLimitedAccounts() == null ? forLimitedAccounts : change.forLimitedAccounts(),
                change.forBots() == null ? forBots : change.forBots());
    }
}
