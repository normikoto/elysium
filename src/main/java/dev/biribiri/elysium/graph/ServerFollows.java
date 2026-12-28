package dev.biribiri.elysium.graph;

import dev.biribiri.elysium.actor.DailyCounts;
import dev.biribiri.elysium.actor.DayRange;
import dev.biribiri.elysium.actor.RankedCount;
import dev.biribiri.elysium.actor.ServerAccounts;
import dev.biribiri.elysium.graph.internal.FollowCountRepository;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Counts the follows between this server and another for the admin API. Requests that haven't been accepted don't count,
 * and totals aren't limited to the range.
 */
@Service
public class ServerFollows {

    private final FollowCountRepository follows;

    ServerFollows(FollowCountRepository follows) {
        this.follows = follows;
    }

    /**
     * Counts follows of the server's accounts.
     */
    public DailyCounts ofServer(ServerAccounts server, DayRange range) {
        return follows.count(server, range, false);
    }

    /**
     * Counts follows by the server's accounts.
     */
    public DailyCounts byServer(ServerAccounts server, DayRange range) {
        return follows.count(server, range, true);
    }

    /**
     * Lists the usernames of the server's accounts with how many followers of each are known here.
     */
    public List<RankedCount> mostFollowed(ServerAccounts server, int limit) {
        return follows.mostFollowed(server, limit);
    }
}
