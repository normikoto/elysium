package dev.biribiri.elysium.content;

import dev.biribiri.elysium.actor.ActiveAccounts;
import dev.biribiri.elysium.actor.DailyCounts;
import dev.biribiri.elysium.actor.DayRange;
import dev.biribiri.elysium.actor.InstanceProperties;
import dev.biribiri.elysium.actor.RankedCount;
import dev.biribiri.elysium.actor.ServerAccounts;
import dev.biribiri.elysium.content.internal.StatusCountRepository;
import dev.biribiri.elysium.media.MediaFiles;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Counts statuses, their tags, languages, and media, and people's interactions with them, for the admin API. Tags are given
 * by their normalized names, and their counts cover the statuses that {@link Trends} counts in a tag's history. Lists have
 * the most first.
 */
@Service
public class StatusCounts {

    /**
     * The key for statuses that don't say what language they're in, as on Mastodon.
     */
    public static final String NO_LANGUAGE = "und";

    private final StatusCountRepository statuses;
    private final MediaFiles files;
    private final String ownDomain;

    StatusCounts(StatusCountRepository statuses, MediaFiles files, InstanceProperties instance) {
        this.statuses = statuses;
        this.files = files;
        this.ownDomain = instance.accountDomain();
    }

    /**
     * Counts local accounts' likes, boosts, and replies to others, other than those they've since undone or deleted.
     */
    public DailyCounts interactions(DayRange range) {
        return statuses.countInteractions(range);
    }

    /**
     * Counts statuses by the server they're from, this one included, with boosts.
     */
    public List<RankedCount> byServer(DayRange range, int limit) {
        return statuses.countByServer(range, ownDomain, limit);
    }

    /**
     * Counts the accounts that were active in the range by the default language they've set for their statuses, leaving out
     * those that haven't set one.
     */
    public List<RankedCount> activeAccountsByLanguage(DayRange range, int limit) {
        var first = ActiveAccounts.firstDayCounted();
        return statuses.countAccountsByLanguage(range.from().isBefore(first) ? first : range.from(), range.to(), limit);
    }

    public DailyCounts tagUses(String tag, DayRange range) {
        return statuses.countTagUses(tag, range);
    }

    /**
     * Counts the accounts that used a tag, each once a day, and once in the total.
     */
    public DailyCounts tagAccounts(String tag, DayRange range) {
        return statuses.countTagAccounts(tag, range);
    }

    /**
     * Counts the servers that a tag was used on, each once a day, and once in the total.
     */
    public DailyCounts tagServers(String tag, DayRange range) {
        return statuses.countTagServers(tag, range, ownDomain);
    }

    public List<RankedCount> tagUsesByServer(String tag, DayRange range, int limit) {
        return statuses.countTagByServer(tag, range, ownDomain, limit);
    }

    public List<RankedCount> tagUsesByLanguage(String tag, DayRange range, int limit) {
        return statuses.countTagByLanguage(tag, range, limit);
    }

    /**
     * Counts a server's statuses that are stored here, with boosts. The total isn't limited to the range.
     */
    public DailyCounts fromServer(ServerAccounts server, DayRange range) {
        return statuses.countOnServer(server, range);
    }

    /**
     * Adds up the bytes of the copies kept here of a server's attachments, without their previews, whose size isn't stored.
     * The total isn't limited to the range.
     */
    public DailyCounts attachmentBytesFromServer(ServerAccounts server, DayRange range) {
        return statuses.sumAttachmentBytes(server, range);
    }

    public List<RankedCount> fromServerByLanguage(ServerAccounts server, DayRange range, int limit) {
        return statuses.countOnServerByLanguage(server, range, limit);
    }

    /**
     * Adds up every file in the media directory, which includes profiles' images and custom emoji. This looks at each one,
     * so callers shouldn't ask often.
     */
    public long mediaBytes() {
        return files.totalSize();
    }
}
