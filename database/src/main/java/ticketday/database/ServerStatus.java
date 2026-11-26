package ticketday.database;

import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Reads MySQL's server-wide status counters (SHOW GLOBAL STATUS). They only grow, so a measurement
 * is the difference between a reading before and after the code under test.
 */
public final class ServerStatus {

    private final JdbcClient jdbcClient;

    public ServerStatus(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public long read(String counter) {
        // SHOW GLOBAL STATUS, not performance_schema.global_status: the table leaves out the Com_* counters
        return jdbcClient.sql("SHOW GLOBAL STATUS LIKE :name")
                .param("name", counter)
                .query((rs, row) -> rs.getLong("Value"))
                .single();
    }
}
