package dev.biribiri.elysium.auth;

import dev.biribiri.elysium.actor.DayRange;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Counts which apps people signed up with, for the admin API.
 */
@Service
public class SignUpSources {

    private final JdbcClient jdbc;

    SignUpSources(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Counts the accounts created in the range that haven't been deleted, by the name of the app that signed them up, most
     * first. An app usually registers again for each person, so its registrations are counted together.
     */
    public List<Source> count(DayRange range, int limit) {
        return jdbc.sql("""
                        SELECT client.client_name, count(*) AS n FROM local_account
                        JOIN actor ON actor.id = local_account.actor_id
                        LEFT JOIN account_credential credential ON credential.actor_id = local_account.actor_id
                        LEFT JOIN oauth2_registered_client client ON client.id = credential.application_id
                        WHERE actor.deleted_at IS NULL AND %s
                        GROUP BY client.client_name ORDER BY n DESC, client.client_name LIMIT :limit
                        """.formatted(DayRange.within("local_account.created_at")))
                .param("start", range.start())
                .param("end", range.end())
                .param("limit", limit)
                .query((rs, _) -> new Source(rs.getString("client_name"), rs.getLong("n")))
                .list();
    }

    /**
     * @param application the app's name, or null for accounts that weren't made with one, or whose app isn't known
     */
    public record Source(@Nullable String application, long accounts) {
    }
}
