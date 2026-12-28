package dev.biribiri.elysium.actor;

import dev.biribiri.elysium.actor.internal.AccountUseRepository;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.Period;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * Which local accounts use the server, by UTC day, for the active account counts that NodeInfo and Mastodon's instance API
 * report, and for the admin API's. A day is as fine as those counts need, and keeps what's stored about when someone is
 * around coarse.
 */
@Service
public class ActiveAccounts {

    public static final int MONTH_DAYS = 30;

    public static final int HALF_YEAR_DAYS = 180;

    /**
     * Long enough for the half-year count, and for the twelve weeks of the instance API. Each account's last day is kept
     * for longer, for {@link #retention}, so a count by day has to leave out what's older than this.
     */
    static final int DAYS_KEPT = HALF_YEAR_DAYS;

    /**
     * NodeInfo and the instance API need no token, and each count reads up to half a year of days, so they're counted at
     * most this often, as the weekly counts are.
     */
    static final Duration COUNTS_KEPT_FOR = Duration.ofHours(1);

    private final AccountUseRepository uses;

    private volatile @Nullable Counted counted;

    /**
     * The day each account's use was last recorded by this node, so that an account writes once a day rather than on each
     * request. Another node writing the same day is harmless, since the insert ignores a day that's already there. It holds
     * one entry per local account that's used the server since this node started.
     */
    private final Map<UUID, LocalDate> recorded = new ConcurrentHashMap<>();

    ActiveAccounts(AccountUseRepository uses) {
        this.uses = uses;
    }

    /**
     * Records that a local account used the server today. It's called on each authenticated request, so it only touches
     * the database the first time each day.
     */
    public void recordUse(UUID actorId) {
        var today = today();
        if (today.equals(recorded.get(actorId))) {
            return;
        }
        uses.insert(actorId, today);
        recorded.put(actorId, today);
    }

    /**
     * The month and half-year counts, which can be up to {@link #COUNTS_KEPT_FOR} old.
     */
    public Counts recentCounts() {
        var now = Instant.now();
        var current = counted;
        if (current == null || current.at().plus(COUNTS_KEPT_FOR).isBefore(now)) {
            current = new Counted(now, new Counts(countActiveWithin(MONTH_DAYS), countActiveWithin(HALF_YEAR_DAYS)));
            counted = current;
        }
        return current.counts();
    }

    /**
     * Counts the active accounts that used the server on any of the last {@code days} days, today included.
     */
    public long countActiveWithin(int days) {
        return uses.countAccountsSince(today().minusDays(days - 1L));
    }

    /**
     * @return how many active accounts used the server in each week since {@code since}, keyed by the Monday the week
     * starts on. Weeks with none are left out.
     */
    public Map<LocalDate, Long> countByWeek(LocalDate since) {
        return uses.countAccountsByWeek(since);
    }

    /**
     * Counts the active accounts used on each day, and on any of them. Days before {@link #DAYS_KEPT} have none.
     */
    public DailyCounts countByDay(DayRange range) {
        return uses.countAccountsByDay(range, firstDayCounted());
    }

    /**
     * How many of the accounts created in each day or month were used in that period or a later one, and so on for each
     * period after it, up to the end of the range. An account counts in every period up to its last use, as on Mastodon.
     *
     * @param byMonth whether periods are months rather than days, which widens the range to whole months
     * @return a cohort for each period in the range, oldest first, even if no account was created in it
     */
    public List<Cohort> retention(DayRange range, boolean byMonth) {
        var first = byMonth ? range.from().withDayOfMonth(1) : range.from();
        var end = byMonth ? range.to().withDayOfMonth(range.to().lengthOfMonth()) : range.to();
        var periods = first.datesUntil(end.plusDays(1), byMonth ? Period.ofMonths(1) : Period.ofDays(1)).toList();
        var accounts = uses.countAccountsByLastUse(new DayRange(first, end), byMonth ? "month" : "day").stream()
                .collect(Collectors.groupingBy(AccountUseRepository.LastUse::created));
        return periods.stream().map(period -> {
            var created = accounts.getOrDefault(period, List.of());
            var total = created.stream().mapToLong(AccountUseRepository.LastUse::accounts).sum();
            var retained = periods.stream().filter(later -> !later.isBefore(period)).map(later -> {
                var used = created.stream()
                        .filter(group -> group.lastUsed() != null && !group.lastUsed().isBefore(later))
                        .mapToLong(AccountUseRepository.LastUse::accounts).sum();
                return new Retained(later, used, total == 0 ? 0 : (double) used / total);
            }).toList();
            return new Cohort(period, retained);
        }).toList();
    }

    /**
     * Removes the days that are too old for the counts, other than each account's last.
     */
    void removeExpired() {
        uses.deleteBefore(firstDayCounted());
    }

    void removeForActor(UUID actorId) {
        uses.deleteForActor(actorId);
        recorded.remove(actorId);
    }

    /**
     * The first day that counts of active accounts cover. What's kept from before it is only some accounts' last day.
     */
    public static LocalDate firstDayCounted() {
        return today().minusDays(DAYS_KEPT);
    }

    private static LocalDate today() {
        return LocalDate.now(ZoneOffset.UTC);
    }

    /**
     * @param month    the accounts used in the last {@link #MONTH_DAYS} days
     * @param halfYear the accounts used in the last {@link #HALF_YEAR_DAYS} days
     */
    public record Counts(long month, long halfYear) {
    }

    /**
     * The accounts created in one period.
     *
     * @param period   the period's first day
     * @param retained that period and each one after it
     */
    public record Cohort(LocalDate period, List<Retained> retained) {
    }

    /**
     * @param period   the period's first day
     * @param accounts how many of the cohort's accounts were used in this period or a later one
     * @param rate     what part of the cohort that is, from 0 to 1
     */
    public record Retained(LocalDate period, long accounts, double rate) {
    }

    private record Counted(Instant at, Counts counts) {
    }
}
