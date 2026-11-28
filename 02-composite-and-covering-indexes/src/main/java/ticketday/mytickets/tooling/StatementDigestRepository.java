package ticketday.mytickets.tooling;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * Diagnostics, not app code: reads performance_schema's statement digests, what the server spent
 * its time on, grouped by statement shape, to find the costliest statement by total time. In a
 * real system, monitoring runs this query (or reads the {@code sys} schema's views over it).
 */
@Repository
public class StatementDigestRepository {

    private final JdbcClient jdbcClient;

    public StatementDigestRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    /**
     * Step 2: the statement shapes that cost this schema the most, costliest first.
     *
     * @see <a href="https://dev.mysql.com/doc/refman/8.4/en/performance-schema-statement-summary-tables.html">Statement summary tables</a>
     */
    public List<DigestSummary> top(int limit) {
        return jdbcClient.sql("""
                SELECT DIGEST_TEXT as digestText, COUNT_STAR as executions, SUM_ROWS_EXAMINED as rowsExamined,
                SUM_ROWS_SENT as rowsSent, SUM_TIMER_WAIT / 1000000000 as totalMillis
                FROM performance_schema.events_statements_summary_by_digest
                ORDER BY totalMillis DESC LIMIT :limit
                """)
                .param("limit", limit)
                .query(DigestSummary.class).list();
    }

    /**
     * Step 2: from the costliest statements, the one worth fixing first, or empty when none is.
     *
     * <p>Total time says where the server's time goes, not whether it's wasted. A statement that sends
     * every row it examines may be expensive, but no index makes it read less: it needs those rows.
     * A statement that examines far more rows than it sends (rows examined per row sent, in
     * {@link DigestSummary}) reads rows only to throw them away, and that's what an index can fix.
     * Choose by both: decide how much waste counts, and which of the wasteful ones costs the most.
     *
     * @param digests the costliest statements, as {@link #top(int)} returns them
     */
    public Optional<DigestSummary> worthFixing(List<DigestSummary> digests) {
        return digests.stream()
                .filter(digest -> digest.wastedMillis() > 0)
                .max(Comparator.comparingDouble(DigestSummary::wastedMillis));
    }
}
