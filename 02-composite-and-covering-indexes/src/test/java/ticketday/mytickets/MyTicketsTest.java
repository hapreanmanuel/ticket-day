package ticketday.mytickets;

import ticketday.mytickets.repository.TicketRepository;
import org.junit.jupiter.api.BeforeEach;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import ticketday.database.ServerStatus;
import ticketday.database.TicketDayDatabase;
import ticketday.mytickets.tooling.DigestSummary;

import java.util.List;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * What every step's test class shares: a ticket table of a million tickets, filled once per test
 * run, the indexes a step needs, and the measurement of one statement.
 */
@SpringBootTest
abstract class MyTicketsTest {

    static final long TICKETS = 1_000_000;
    /**
     * Buys 5 tickets at once, 4,000 times over five years: 20,000 tickets.
     */
    static final long HEAVY_PLAYER = 1;
    static final long HEAVY_PLAYER_TICKETS = 20_000;
    /**
     * Buys 5 tickets at once, 4 times: 20 tickets, about what most players have.
     */
    static final long TYPICAL_PLAYER = 7;
    static final long TYPICAL_PLAYER_TICKETS = 20;
    static final int LIST_SIZE = 20;
    /**
     * How the ticket list's statement appears in the digests, whichever player it ran for.
     */
    static final String LIST_DIGEST_MARK = "`player_id` = ? ORDER BY `sold_at`";

    /**
     * The indexes the migrations create; useIndexes drops every other one.
     */
    private static final List<String> MIGRATION_INDEXES =
            List.of("PRIMARY", "uk_ticket_channel_ref", "fk_ticket_draw", "ix_ticket_player");

    private static boolean filled;
    private static List<String> extraIndexes = List.of();

    final Logger log = LoggerFactory.getLogger(getClass());

    @Autowired
    JdbcClient jdbcClient;

    @Autowired
    TicketRepository ticketRepository;

    ServerStatus serverStatus;


    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        TicketDayDatabase.register(registry, "");
    }

    @BeforeEach
    void startWithAMillionTickets() {
        serverStatus = new ServerStatus(jdbcClient);
        if (!filled) {
            fill();
            filled = true;
        }
    }

    /**
     * Five years of sales, generated inside the server: 520 draws, 50,000 players, and a million
     * tickets bought 5 at a time. Player 1 makes every 50th purchase; the rest spread evenly over
     * the other players. Ticket ids follow the order of sale, as an AUTO_INCREMENT key would.
     */
    private void fill() {
        final long start = System.nanoTime();
        jdbcClient.sql("DELETE FROM ticket").update();
        jdbcClient.sql("DELETE FROM player").update();
        jdbcClient.sql("DELETE FROM draw").update();
        // generated data, not business changes: leave it out of the binary log, which also lives in memory
        jdbcClient.sql("SET SESSION sql_log_bin = 0").update();
        jdbcClient.sql("""
                INSERT INTO draw (draw_id, game, draw_at, sales_close_at)
                WITH RECURSIVE seq (n) AS (SELECT 1 UNION ALL SELECT n + 1 FROM seq WHERE n < 520)
                SELECT n, 'LOTTO_6_49',
                       TIMESTAMP '2021-12-01 19:25:00' + INTERVAL n * 84 HOUR,
                       TIMESTAMP '2021-12-01 19:00:00' + INTERVAL n * 84 HOUR
                FROM seq""").update();
        jdbcClient.sql("""
                INSERT INTO player (player_id, email, created_at)
                WITH RECURSIVE seq (n) AS (SELECT 0 UNION ALL SELECT n + 1 FROM seq WHERE n < 999)
                SELECT a.n * 1000 + b.n + 1, CONCAT('player-', a.n * 1000 + b.n + 1, '@example.test'),
                       TIMESTAMP '2021-11-01 00:00:00'
                FROM seq a JOIN seq b
                WHERE a.n < 50""").update();
        // purchase p = (ticket_id - 1) DIV 5, one every 785 seconds
        jdbcClient.sql("""
                INSERT INTO ticket (ticket_id, draw_id, player_id, sales_channel, channel_ref, numbers, stake_cents, sold_at)
                WITH RECURSIVE seq (n) AS (SELECT 0 UNION ALL SELECT n + 1 FROM seq WHERE n < 999),
                     ids (id) AS (SELECT a.n * 1000 + b.n + 1 FROM seq a JOIN seq b)
                SELECT id,
                       LEAST(520, (id - 1) DIV 5 * 785 DIV (84 * 3600) + 1),
                       IF((id - 1) DIV 5 % 50 = 0, 1, 2 + (id - 1) DIV 5 % 49999),
                       'APP', CONCAT('ORD-', id), '03 11 19 27 38 45', 120 * (1 + id % 5),
                       TIMESTAMP '2021-12-01 00:00:00' + INTERVAL (id - 1) DIV 5 * 785 SECOND
                FROM ids""").update();
        jdbcClient.sql("SET SESSION sql_log_bin = 1").update();
        jdbcClient.sql("ANALYZE TABLE ticket, player, draw").query().listOfRows();
        extraIndexes = List.of();
        log.info("filled the ticket table: {} tickets in {} ms",
                String.format("%,d", TICKETS), String.format("%,d", (System.nanoTime() - start) / 1_000_000));
    }

    /**
     * Leaves the ticket table with the migrations' indexes plus the given ones, each a CREATE INDEX
     * statement. Building an index over a million rows takes a second or two, so it's skipped when
     * the table already has exactly these.
     */
    void useIndexes(String... createStatements) {
        final List<String> wanted = List.of(createStatements);
        if (wanted.equals(extraIndexes)) {
            return;
        }
        extraIndexes = null;
        final List<String> others = jdbcClient.sql("""
                        SELECT DISTINCT index_name FROM information_schema.statistics
                        WHERE table_schema = DATABASE() AND table_name = 'ticket'""")
                .query(String.class).list().stream()
                .filter(name -> !MIGRATION_INDEXES.contains(name))
                .toList();
        for (String name : others) {
            jdbcClient.sql("DROP INDEX `" + name + "` ON ticket").update();
        }
        for (String create : wanted) {
            jdbcClient.sql(create).update();
        }
        extraIndexes = wanted;
    }

    /**
     * The app's traffic in one burst, as the digests will see it: 300 ticket detail views, 100
     * typical players' ticket lists and 5 heavy players' ticket lists.
     */
    void serveTraffic() {
        for (long i = 1; i <= 300; i++) {
            jdbcClient.sql("SELECT ticket_id, draw_id, numbers, stake_cents, sold_at FROM ticket WHERE ticket_id = :id")
                    .param("id", i * 3_001)
                    .query().listOfRows();
        }
        for (long player = 2; player < 102; player++) {
            ticketRepository.latest(player, LIST_SIZE);
        }
        for (int i = 0; i < 5; i++) {
            ticketRepository.latest(HEAVY_PLAYER, LIST_SIZE);
        }
    }

    void emptyTheDigests() {
        jdbcClient.sql("TRUNCATE TABLE performance_schema.events_statements_summary_by_digest").update();
    }

    /**
     * Logs the digests as a table, with rows examined per row sent: the waste in each statement.
     */
    void logDigests(String label, List<DigestSummary> digests) {
        final StringBuilder table = new StringBuilder(label).append('\n').append(String.format("  %10s %14s %10s %14s %9s  %s",
                "executions", "rows examined", "rows sent", "examined/sent", "total ms", "statement"));
        for (DigestSummary digest : digests) {
            table.append('\n').append(String.format("  %,10d %,14d %,10d %,14d %,9d  %s",
                    digest.executions(), digest.rowsExamined(), digest.rowsSent(),
                    digest.rowsExamined() / Math.max(1, digest.rowsSent()), digest.totalMillis(),
                    digest.digestText()));
        }
        log.info("{}", table);
    }

    /**
     * What the server did for one statement, from performance_schema, and how it planned it.
     */
    record Measurement(long rowsExamined, long rowsSent, long rowsSorted, boolean fullScan, long pageReads,
                       long micros, String plan) {
    }

    /**
     * Runs code that sends one SELECT on the ticket table, and measures that statement: rows
     * examined, sent and sorted, and whether it scanned a whole table or index, from
     * performance_schema.events_statements_history; the buffer pool pages it read, from the server
     * status. Prints the numbers and the statement's EXPLAIN ANALYZE, passing or not; the plan
     * it returns is EXPLAIN FORMAT=TREE, which shows the same shape without running the statement.
     */
    <T> Measurement measure(String label, Supplier<T> query) {
        final long pageReadsBefore = serverStatus.read("Innodb_buffer_pool_read_requests");
        final long start = System.nanoTime();

        query.get();

        final long micros = (System.nanoTime() - start) / 1_000;
        final long pageReads = serverStatus.read("Innodb_buffer_pool_read_requests") - pageReadsBefore;
        final var statement = jdbcClient.sql("""
                        SELECT SQL_TEXT, ROWS_EXAMINED, ROWS_SENT, SORT_ROWS, SELECT_SCAN
                        FROM performance_schema.events_statements_history
                        WHERE EVENT_NAME = 'statement/sql/select'
                          AND SQL_TEXT LIKE '%ticket%' AND SQL_TEXT NOT LIKE '%performance_schema%'
                        ORDER BY TIMER_START DESC
                        LIMIT 1""")
                .query().singleRow();
        final String sql = (String) statement.get("SQL_TEXT");
        final Measurement measurement = new Measurement(
                ((Number) statement.get("ROWS_EXAMINED")).longValue(),
                ((Number) statement.get("ROWS_SENT")).longValue(),
                ((Number) statement.get("SORT_ROWS")).longValue(),
                ((Number) statement.get("SELECT_SCAN")).longValue() > 0,
                pageReads, micros,
                String.join("\n", jdbcClient.sql("EXPLAIN FORMAT=TREE " + sql).query(String.class).list()));
        final String analyzed = jdbcClient.sql("EXPLAIN ANALYZE " + sql).query(String.class).list().stream()
                .flatMap(String::lines)
                .map(line -> "    " + line)
                .collect(Collectors.joining("\n"));
        log.info("{}", String.format("""
                        %s
                          rows examined  %,9d
                          rows sent      %,9d
                          rows sorted    %,9d
                          full scan      %9s
                          page reads     %,9d
                          time           %,9.1f ms
                          %s
                        %s""", label, measurement.rowsExamined(), measurement.rowsSent(), measurement.rowsSorted(),
                measurement.fullScan() ? "yes" : "no", measurement.pageReads(), micros / 1000.0, sql, analyzed));
        return measurement;
    }
}
